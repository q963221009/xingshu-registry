<template>
  <div class="reg-card">
    <!-- 顶部形态与健康度摘要过滤带 -->
    <div class="stat-strip">
      <button class="stat-chip" :class="{ active: quickFilter === 'ALL' }" @click="quickFilter = 'ALL'; page = 1">
        <span class="chip-dot blue" />全部应用<span class="chip-count">{{ apps.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: quickFilter === 'QIANKUN_MICRO_APP' }" @click="quickFilter = 'QIANKUN_MICRO_APP'; page = 1">
        <span class="chip-dot violet" />微前端<span class="chip-count">{{ countByType('QIANKUN_MICRO_APP') }}</span>
      </button>
      <button class="stat-chip" :class="{ active: quickFilter === 'STANDALONE_WEB' }" @click="quickFilter = 'STANDALONE_WEB'; page = 1">
        <span class="chip-dot cyan" />独立 Web<span class="chip-count">{{ countByType('STANDALONE_WEB') }}</span>
      </button>
      <button class="stat-chip" :class="{ active: quickFilter === 'H5_APP' }" @click="quickFilter = 'H5_APP'; page = 1">
        <span class="chip-dot green" />移动 H5<span class="chip-count">{{ countByType('H5_APP') }}</span>
      </button>
      <button class="stat-chip" :class="{ active: quickFilter === 'CANARY' }" @click="quickFilter = 'CANARY'; page = 1">
        <span class="chip-dot amber" />灰度中<span class="chip-count">{{ canaryCount }}</span>
      </button>
      <button class="stat-chip" :class="{ active: quickFilter === 'UNHEALTHY' }" @click="quickFilter = 'UNHEALTHY'; page = 1">
        <span class="chip-dot coral" />异常 / 维护<span class="chip-count">{{ unhealthyCount }}</span>
      </button>
    </div>

    <!-- 工具栏 -->
    <div class="list-toolbar">
      <div class="toolbar-filters">
        <el-select :model-value="globalNs" style="width: 145px" @change="onNsChange">
          <el-option label="全部命名空间" value="" />
          <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索应用名称、appCode 或入口..."
          clearable
          style="width: 240px"
          @input="page = 1"
          @keyup.enter="loadApps"
          @clear="loadApps"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-segmented v-model="viewMode" :options="[{ label: '列表视图', value: 'table' }, { label: '卡片视图', value: 'cards' }]" size="small" />
      </div>
      <div class="toolbar-actions">
        <el-button @click="openManifest">Manifest 灰度预览</el-button>
        <el-button v-if="canWrite" :loading="probingAll" @click="runProbeAll">全量探活</el-button>
        <el-button v-if="canWrite" :loading="seeding" @click="seedDwl">导入示例名册</el-button>
        <el-button v-if="canWrite" type="primary" @click="openEdit(null)">注册前端应用</el-button>
      </div>
    </div>

    <!-- 模式一：清爽规整列表视图 -->
    <el-table v-if="viewMode === 'table'" v-loading="loading" :data="pagedApps" stripe>
      <el-table-column prop="appName" label="前端应用" min-width="210" sortable>
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-title">{{ row.appName }}</span>
              <button class="copy-mini" title="复制 appCode" @click.stop="copyText(row.appCode, '已复制应用标识')">
                <el-icon size="13"><CopyDocument /></el-icon>
              </button>
            </div>
            <span class="cell-sub mono">{{ row.appCode }} · {{ row.namespaceId }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="形态" width="118">
        <template #default="{ row }">
          <span class="reg-pill" :class="typePillClass(row.appType)">{{ typeLabel(row.appType) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="入口地址 / 路由" min-width="205">
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-sub mono" style="color: var(--reg-ink-body); font-weight: 600" :title="row.entryUrl">{{ row.entryUrl || '-' }}</span>
              <button v-if="row.entryUrl" class="copy-mini" title="复制入口地址" @click.stop="copyText(row.entryUrl, '已复制入口地址')">
                <el-icon size="13"><CopyDocument /></el-icon>
              </button>
            </div>
            <span v-if="row.activeRule" class="cell-sub mono">rule: {{ row.activeRule }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="版本 / 灰度" width="145">
        <template #default="{ row }">
          <div class="cell-main">
            <span class="mono" style="font-weight: 700; font-size: 13px">{{ row.version }}</span>
            <span v-if="row.grayVersion" class="reg-pill warn mono" style="width: fit-content; height: 20px; font-size: 11px">灰度 {{ row.grayVersion }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="主动探活" width="155">
        <template #default="{ row }">
          <el-tooltip :disabled="!row.lastError" :content="row.lastError" placement="top">
            <span class="reg-pill" :class="healthPillClass(row.healthStatus)">
              <i class="dot" />{{ healthLabel(row.healthStatus) }}
              <span v-if="row.lastLatencyMs > 0" class="mono">{{ row.lastLatencyMs }}ms</span>
            </span>
          </el-tooltip>
        </template>
      </el-table-column>

      <el-table-column label="关联后端服务" min-width="175">
        <template #default="{ row }">
          <div class="up-row">
            <span v-for="u in (row.upstreamSummary || []).slice(0, 2)" :key="u" class="up-chip mono">{{ u }}</span>
            <el-tooltip v-if="(row.upstreamSummary?.length || 0) > 2" :content="(row.upstreamSummary || []).join(' · ')" placement="top">
              <span class="up-more mono">+{{ (row.upstreamSummary?.length || 0) - 2 }}</span>
            </el-tooltip>
            <span v-if="!row.upstreamSummary?.length" style="color: var(--reg-ink-mute)">-</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="接流" width="84" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.enabled"
            :disabled="!canWrite"
            inline-prompt
            active-text="上线"
            inactive-text="维护"
            @change="(v: any) => toggle(row, Boolean(v))"
          />
        </template>
      </el-table-column>

      <el-table-column label="操作" width="160" fixed="right" align="right">
        <template #default="{ row }">
          <div class="row-actions">
            <el-button link type="primary" @click="probeOne(row)">探活</el-button>
            <el-button v-if="canWrite" link type="primary" @click="openEdit(row)">配置</el-button>
            <el-dropdown trigger="click" @command="(c: string) => onRowCommand(c, row)">
              <el-button link type="primary">更多</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="isHttpUrl(row.entryUrl)" command="openUrl">新窗口访问</el-dropdown-item>
                  <el-dropdown-item command="copyEntry">复制入口地址</el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="delete" divided style="color: #be2132">删除注册记录</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="当前筛选条件下暂无前端应用" :image-size="64" />
      </template>
    </el-table>

    <!-- 模式二：全景运维卡片视图 -->
    <div v-else v-loading="loading" class="app-card-grid">
      <div v-for="row in pagedApps" :key="`${row.namespaceId}-${row.appCode}`" class="fe-card" :class="{ disabled: !row.enabled }">
        <div class="fe-head">
          <div class="fe-title-wrap">
            <div class="fe-name">{{ row.appName }}</div>
            <div class="fe-code mono">{{ row.appCode }} · {{ row.namespaceId }}</div>
          </div>
          <span class="reg-pill" :class="healthPillClass(row.healthStatus)">
            <i class="dot" />{{ healthLabel(row.healthStatus) }}
            <span v-if="row.lastLatencyMs > 0" class="mono">{{ row.lastLatencyMs }}ms</span>
          </span>
        </div>

        <div class="fe-body">
          <div class="fe-meta-row">
            <span class="reg-pill" :class="typePillClass(row.appType)">{{ typeLabel(row.appType) }}</span>
            <span class="mono fe-ver">{{ row.version }}</span>
            <span v-if="row.grayVersion" class="reg-pill warn mono">灰度 {{ row.grayVersion }}</span>
          </div>
          <div class="fe-url mono" :title="row.entryUrl">{{ row.entryUrl || '-' }}</div>
          <div v-if="row.upstreamSummary?.length" class="up-row">
            <span v-for="u in row.upstreamSummary.slice(0, 3)" :key="u" class="up-chip mono">{{ u }}</span>
            <span v-if="row.upstreamSummary.length > 3" class="up-more mono">+{{ row.upstreamSummary.length - 3 }}</span>
          </div>
        </div>

        <div class="fe-foot">
          <el-switch
            :model-value="row.enabled"
            :disabled="!canWrite"
            size="small"
            inline-prompt
            active-text="上线"
            inactive-text="维护"
            @change="(v: any) => toggle(row, Boolean(v))"
          />
          <div class="row-actions">
            <el-button link type="primary" size="small" @click="probeOne(row)">探活</el-button>
            <el-button v-if="canWrite" link type="primary" size="small" @click="openEdit(row)">灰度配置</el-button>
          </div>
        </div>
      </div>
      <el-empty v-if="!pagedApps.length" description="暂无匹配的前端应用" :image-size="64" style="grid-column: 1 / -1" />
    </div>

    <!-- 底部分页条 -->
    <div class="table-footer">
      <span class="footer-meta mono">共 {{ filteredApps.length }} 个前端应用（全部 {{ apps.length }}）</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="filteredApps.length"
        :page-sizes="[12, 24, 50]"
        layout="sizes, prev, pager, next"
        size="small"
        background
      />
    </div>

    <!-- 居中模态框：注册/编辑前端应用与可视化灰度租户标签 -->
    <el-dialog
      v-model="editVisible"
      :title="form.isEdit ? `前端治理 · ${form.appCode}` : '注册前端应用 / 微前端子应用'"
      width="740px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="form" label-position="top">
        <div class="form-grid">
          <el-form-item label="命名空间">
            <el-select v-model="form.namespaceId" :disabled="form.isEdit" style="width: 100%">
              <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
            </el-select>
          </el-form-item>
          <el-form-item label="前端形态">
            <el-select v-model="form.appType" style="width: 100%">
              <el-option label="微前端子应用 (qiankun)" value="QIANKUN_MICRO_APP" />
              <el-option label="独立 Web 门户" value="STANDALONE_WEB" />
              <el-option label="移动端 H5" value="H5_APP" />
              <el-option label="微信小程序" value="MINIAPP" />
            </el-select>
          </el-form-item>
          <el-form-item label="应用标识 (appCode)">
            <el-input v-model="form.appCode" :disabled="form.isEdit" placeholder="例如 dwl_app-ai 或 dwl-website" />
          </el-form-item>
          <el-form-item label="显示名称">
            <el-input v-model="form.appName" placeholder="例如 AI 能力中心" />
          </el-form-item>
          <el-form-item label="正式入口地址 (entryUrl)">
            <el-input v-model="form.entryUrl" placeholder="/app-ai/ 或 https://portal.example.com/" />
          </el-form-item>
          <el-form-item label="路由激活规则 (activeRule)">
            <el-input v-model="form.activeRule" placeholder="/app-ai" />
          </el-form-item>
          <el-form-item label="健康探活地址 (内网 Service 或 HTTPS)">
            <el-input v-model="form.healthUrl" placeholder="http://dwl-ai-web-pc:80/" />
          </el-form-item>
          <el-form-item label="当前正式版本">
            <el-input v-model="form.version" placeholder="v20261218-0001" />
          </el-form-item>
          <el-form-item label="灰度版本（可选）">
            <el-input v-model="form.grayVersion" placeholder="v20261218-canary" />
          </el-form-item>
          <el-form-item label="灰度入口地址（可选）">
            <el-input v-model="form.grayEntryUrl" placeholder="/dwl_app-ai-canary/" />
          </el-form-item>
        </div>

        <el-form-item label="灰度命中租户（回车快速添加标签）">
          <div class="canary-tag-box">
            <el-tag
              v-for="t in canaryTenants"
              :key="t"
              closable
              effect="light"
              type="warning"
              @close="removeCanaryTenant(t)"
            >
              tenant:{{ t }}
            </el-tag>
            <el-input
              v-model="canaryInput"
              size="small"
              placeholder="输入租户码（如 demo）按回车添加"
              style="width: 220px"
              @keyup.enter.prevent="addCanaryTenant"
            />
          </div>
        </el-form-item>

        <el-form-item label="关联后端微服务（逗号分隔，自动联动健康实例数）">
          <el-input v-model="form.upstreamServices" placeholder="dwl-ai,dwl-system" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveApp">保存前端注册信息</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：微前端动态 Manifest 发现与灰度模拟 -->
    <el-dialog
      v-model="manifestVisible"
      title="动态前端 Manifest 发现与灰度路由模拟"
      width="860px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="list-toolbar" style="margin-bottom: 12px">
        <div class="toolbar-filters">
          <el-select v-model="mNs" style="width: 145px" @change="loadManifest">
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
          </el-select>
          <el-input v-model="mTenant" placeholder="输入模拟租户码（如 demo）测试灰度" style="width: 250px" @keyup.enter="loadManifest" />
          <el-button type="primary" @click="loadManifest">模拟拉取</el-button>
        </div>
        <div class="toolbar-actions">
          <el-segmented v-model="manifestView" :options="[{ label: '表格解析', value: 'table' }, { label: 'JSON 原文', value: 'json' }]" size="small" />
          <el-button size="small" @click="copyText(JSON.stringify(manifestData, null, 2), '已复制 Manifest JSON')">复制 JSON</el-button>
        </div>
      </div>

      <el-table v-if="manifestView === 'table'" :data="manifestData" max-height="420" stripe size="small">
        <el-table-column prop="appCode" label="应用码" width="160">
          <template #default="{ row }"><span class="mono" style="font-weight: 700">{{ row.appCode }}</span></template>
        </el-table-column>
        <el-table-column prop="appName" label="名称" width="140" />
        <el-table-column prop="entry" label="解析入口 (entry)" min-width="200">
          <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.entry || row.entryUrl }}</span></template>
        </el-table-column>
        <el-table-column label="命中版本" width="165">
          <template #default="{ row }">
            <span class="mono" style="font-weight: 600">{{ row.version }}</span>
            <span v-if="row.canary || row.grayHit" class="reg-pill warn" style="margin-left: 6px">命中灰度</span>
          </template>
        </el-table-column>
      </el-table>
      <pre v-else class="manifest-pre mono">{{ JSON.stringify(manifestData, null, 2) }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { CopyDocument, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { registryApi, type FrontendAppItem, type NamespaceItem } from '../api/registry'
import { copyText } from '../utils/diff'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  initialKeyword?: string
  canWrite: boolean
}>()

const emit = defineEmits<{
  (e: 'update:globalNs', v: string): void
}>()

const keyword = ref(props.initialKeyword || '')
const quickFilter = ref<'ALL' | 'QIANKUN_MICRO_APP' | 'STANDALONE_WEB' | 'H5_APP' | 'MINIAPP' | 'CANARY' | 'UNHEALTHY'>('ALL')
const viewMode = ref<'table' | 'cards'>('table')
const loading = ref(false)
const probingAll = ref(false)
const seeding = ref(false)
const apps = ref<FrontendAppItem[]>([])
const page = ref(1)
const pageSize = ref(12)

const editVisible = ref(false)
const saving = ref(false)
const canaryInput = ref('')
const canaryTenants = ref<string[]>([])

const form = reactive({
  isEdit: false,
  namespaceId: 'prod',
  appCode: '',
  appName: '',
  appType: 'QIANKUN_MICRO_APP' as FrontendAppItem['appType'],
  entryUrl: '',
  activeRule: '',
  healthUrl: '',
  version: 'v1.0.0',
  grayVersion: '',
  grayEntryUrl: '',
  grayRules: '',
  upstreamServices: '',
  enabled: true,
  description: '',
})

const manifestVisible = ref(false)
const manifestView = ref<'table' | 'json'>('table')
const mNs = ref('prod')
const mTenant = ref('')
const manifestData = ref<Array<Record<string, any>>>([])

const canaryCount = computed(() => apps.value.filter((a) => Boolean(a.grayVersion && a.grayVersion.trim())).length)
const unhealthyCount = computed(() => apps.value.filter((a) => !a.enabled || a.healthStatus === 'DOWN' || a.healthStatus === 'DEGRADED').length)

function countByType(t: string) {
  return apps.value.filter((a) => a.appType === t).length
}

const filteredApps = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return apps.value.filter((a) => {
    if (quickFilter.value === 'CANARY' && !(a.grayVersion && a.grayVersion.trim())) return false
    if (quickFilter.value === 'UNHEALTHY' && a.enabled && a.healthStatus === 'HEALTHY') return false
    if (['QIANKUN_MICRO_APP', 'STANDALONE_WEB', 'H5_APP', 'MINIAPP'].includes(quickFilter.value) && a.appType !== quickFilter.value) {
      return false
    }
    if (kw) {
      const hay = `${a.appName} ${a.appCode} ${a.entryUrl || ''} ${a.activeRule || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

const pagedApps = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredApps.value.slice(start, start + pageSize.value)
})

function onNsChange(v: string) {
  emit('update:globalNs', v)
}

function isHttpUrl(u?: string) {
  return Boolean(u && /^https?:\/\//i.test(u))
}

function typeLabel(t: string) {
  return ({ QIANKUN_MICRO_APP: '微前端', STANDALONE_WEB: '独立 Web', H5_APP: '移动 H5', MINIAPP: '小程序' } as any)[t] || t
}
function typePillClass(t: string) {
  return ({ QIANKUN_MICRO_APP: 'violet', STANDALONE_WEB: 'info', H5_APP: 'ok', MINIAPP: 'warn' } as any)[t] || 'info'
}
function healthLabel(s: string) {
  return ({ HEALTHY: '健康', DEGRADED: '缓慢', DOWN: '异常', UNKNOWN: '待探活' } as any)[s] || s
}
function healthPillClass(s: string) {
  return ({ HEALTHY: 'ok', DEGRADED: 'warn', DOWN: 'err', UNKNOWN: 'info' } as any)[s] || 'info'
}

async function loadApps() {
  loading.value = true
  try {
    apps.value = await registryApi.listFrontendApps(props.globalNs, '', '')
    page.value = 1
  } catch (e: any) {
    ElMessage.error(e?.message || '加载前端应用失败')
  } finally {
    loading.value = false
  }
}

function parseGrayRules(raw: string): string[] {
  if (!raw) return []
  return raw
    .replace(/^tenant:/i, '')
    .split(/[,;\s]+/)
    .map((s) => s.replace(/^tenant:/i, '').trim())
    .filter(Boolean)
}

function addCanaryTenant() {
  const t = canaryInput.value.trim().replace(/^tenant:/i, '')
  if (t && !canaryTenants.value.includes(t)) {
    canaryTenants.value.push(t)
  }
  canaryInput.value = ''
}

function removeCanaryTenant(t: string) {
  canaryTenants.value = canaryTenants.value.filter((x) => x !== t)
}

function openEdit(row: FrontendAppItem | null) {
  canaryInput.value = ''
  if (!row) {
    Object.assign(form, {
      isEdit: false, namespaceId: props.globalNs || 'prod', appCode: '', appName: '',
      appType: 'QIANKUN_MICRO_APP', entryUrl: '', activeRule: '', healthUrl: '',
      version: 'v1.0.0', grayVersion: '', grayEntryUrl: '', grayRules: '',
      upstreamServices: '', enabled: true, description: '',
    })
    canaryTenants.value = []
  } else {
    Object.assign(form, { ...row, isEdit: true })
    canaryTenants.value = parseGrayRules(row.grayRules || '')
  }
  editVisible.value = true
}

async function saveApp() {
  if (!form.appCode.trim() || !form.appName.trim()) {
    ElMessage.warning('请填写应用标识与名称')
    return
  }
  addCanaryTenant()
  form.grayRules = canaryTenants.value.length ? `tenant:${canaryTenants.value.join(',')}` : ''
  saving.value = true
  try {
    await registryApi.upsertFrontendApp({ ...form })
    ElMessage.success('前端应用注册信息已保存')
    editVisible.value = false
    loadApps()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggle(row: FrontendAppItem, enabled: boolean) {
  try {
    await registryApi.toggleFrontendApp(row.namespaceId, row.appCode, enabled)
    ElMessage.success(enabled ? '前端应用已恢复上线' : '前端应用已摘流进入维护态')
    loadApps()
  } catch (e: any) {
    ElMessage.error(e?.message || '切换状态失败')
  }
}

async function probeOne(row: FrontendAppItem) {
  try {
    const res = await registryApi.probeFrontendApp(row.namespaceId, row.appCode)
    ElMessage.success(`${row.appCode} 探活完成：${healthLabel(res.healthStatus)} (${res.lastLatencyMs}ms)`)
    loadApps()
  } catch (e: any) {
    ElMessage.error(e?.message || '探活失败')
  }
}

async function runProbeAll() {
  probingAll.value = true
  try {
    const res = await registryApi.probeAllFrontendApps(props.globalNs)
    ElMessage.success(`全量探活完成：健康 ${res.healthy} / 共检测 ${res.checked}`)
    loadApps()
  } catch (e: any) {
    ElMessage.error(e?.message || '全量探活失败')
  } finally {
    probingAll.value = false
  }
}

async function seedDwl() {
  seeding.value = true
  try {
    const res = await registryApi.seedDwlFrontendApps(props.globalNs || 'prod')
    ElMessage.success(`已导入 DWL 全景前端名册 ${res.seeded} 项，正在执行探活...`)
    await loadApps()
    await runProbeAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '一键导入失败')
  } finally {
    seeding.value = false
  }
}

async function onRowCommand(cmd: string, row: FrontendAppItem) {
  if (cmd === 'openUrl' && isHttpUrl(row.entryUrl)) {
    window.open(row.entryUrl, '_blank', 'noopener,noreferrer')
    return
  }
  if (cmd === 'copyEntry') {
    copyText(row.entryUrl || row.appCode, '已复制入口地址')
    return
  }
  if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm(`确认删除前端应用 ${row.appName} (${row.appCode}) 的注册记录？`, '删除确认', {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
      })
      await registryApi.deleteFrontendApp(row.namespaceId, row.appCode)
      ElMessage.success('已删除前端应用注册记录')
      loadApps()
    } catch {}
  }
}

function openManifest() {
  mNs.value = props.globalNs || 'prod'
  manifestVisible.value = true
  loadManifest()
}

async function loadManifest() {
  try {
    const typeArg = ['QIANKUN_MICRO_APP', 'STANDALONE_WEB', 'H5_APP', 'MINIAPP'].includes(quickFilter.value)
      ? quickFilter.value
      : ''
    manifestData.value = await registryApi.previewFrontendManifest(mNs.value, typeArg, mTenant.value.trim())
  } catch (e: any) {
    ElMessage.error(e?.message || '拉取 Manifest 失败')
  }
}

watch(() => props.globalNs, loadApps)
watch(() => props.initialKeyword, (v) => {
  if (v !== undefined) keyword.value = v
})

onMounted(loadApps)
</script>

<style scoped lang="scss">
.up-row {
  display: flex;
  align-items: center;
  gap: 5px;
  flex-wrap: nowrap;
  overflow: hidden;
}

.up-chip {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: var(--reg-sunken);
  color: var(--reg-ink-body);
  white-space: nowrap;
}

.up-more {
  font-size: 11px;
  font-weight: 700;
  padding: 2px 6px;
  border-radius: 6px;
  background: var(--reg-brand-wash);
  color: var(--reg-brand-deep);
  cursor: pointer;
}

.app-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(310px, 1fr));
  gap: 14px;
}

.fe-card {
  background: #ffffff;
  border: 1px solid var(--reg-line);
  border-radius: 13px;
  padding: 15px 16px;
  display: flex;
  flex-direction: column;
  gap: 11px;
  transition: transform 160ms ease-out, border-color 160ms ease-out, box-shadow 160ms ease-out;
  &:hover {
    transform: translateY(-2px);
    border-color: rgba(43, 69, 197, 0.3);
    box-shadow: var(--reg-shadow-raised);
  }
  &.disabled {
    opacity: 0.78;
    background: #fafafa;
  }
}

.fe-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.fe-title-wrap {
  min-width: 0;
  .fe-name { font-size: 14.5px; font-weight: 700; color: var(--reg-ink); }
  .fe-code { font-size: 11.5px; color: var(--reg-ink-mute); margin-top: 2px; }
}

.fe-body {
  display: flex;
  flex-direction: column;
  gap: 7px;
}

.fe-meta-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  .fe-ver { font-size: 12px; font-weight: 700; color: var(--reg-ink-body); }
}

.fe-url {
  font-size: 12px;
  color: var(--reg-ink-mute);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.fe-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 9px;
  border-top: 1px solid var(--reg-line);
}

.form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 14px;
}

.canary-tag-box {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  width: 100%;
  padding: 8px 10px;
  border-radius: 10px;
  border: 1px solid var(--reg-line-ctl);
  background: #f8fafd;
}

.manifest-pre {
  margin: 0;
  padding: 14px;
  max-height: 420px;
  overflow: auto;
  border-radius: 12px;
  background: var(--reg-sunken);
  font-size: 12px;
  line-height: 1.5;
}
</style>
