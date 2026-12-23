<template>
  <div class="reg-card">
    <div class="apps-head">
      <el-segmented
        v-model="subTab"
        :options="[
          { label: `前端微应用 (${frontendApps.length})`, value: 'frontend' },
          { label: `AI & MCP 资产 (${aiAssets.length})`, value: 'ai' },
        ]"
      />
      <div class="apps-actions">
        <template v-if="subTab === 'frontend'">
          <el-input v-model="feKeyword" placeholder="搜索应用名、标识..." clearable style="width: 210px">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <el-segmented v-model="feView" size="small" :options="[{ label: '列表', value: 'table' }, { label: '卡片', value: 'cards' }]" />
          <el-button @click="openManifest">Manifest 预览</el-button>
          <el-button v-if="canWrite" :loading="probingFe" @click="probeAllFe">全量探活</el-button>
          <el-button v-if="canWrite" type="primary" @click="openFeEdit(null)">注册前端应用</el-button>
        </template>
        <template v-else>
          <el-input v-model="aiKeyword" placeholder="搜索编码、名称、能力..." clearable style="width: 210px">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <el-select v-model="aiTypeFilter" style="width: 140px" clearable placeholder="全部类型">
            <el-option label="MCP 服务" value="MCP" />
            <el-option label="A2A Agent" value="A2A_AGENT" />
            <el-option label="模型端点" value="MODEL" />
          </el-select>
          <el-button v-if="canWrite" :loading="probingAi" @click="probeAllAi">全量探活</el-button>
          <el-button v-if="canWrite" type="primary" @click="openAiEdit(null)">注册 AI 资产</el-button>
        </template>
      </div>
    </div>

    <!-- 前端微应用 -->
    <template v-if="subTab === 'frontend'">
      <el-table v-if="feView === 'table'" v-loading="loadingFe" :data="filteredFe" stripe>
        <el-table-column label="应用名称" min-width="200">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="cell-title">{{ row.appName }}</span>
              <span class="cell-sub mono">{{ row.appCode }} · {{ row.namespaceId }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="形态" width="108">
          <template #default="{ row }">
            <span class="reg-pill" :class="feTypeClass(row.appType)">{{ feTypeLabel(row.appType) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="入口地址" min-width="210">
          <template #default="{ row }">
            <span class="mono" style="font-size: 12.5px; color: var(--reg-ink-body)">{{ row.entryUrl || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="版本 / 灰度" width="130">
          <template #default="{ row }">
            <span class="mono" style="font-weight: 700">{{ row.version }}</span>
            <span v-if="row.grayVersion" class="reg-pill warn mono" style="margin-left: 6px; height: 20px; font-size: 11px">{{ row.grayVersion }}</span>
          </template>
        </el-table-column>
        <el-table-column label="探活" width="128">
          <template #default="{ row }">
            <el-tooltip :disabled="!row.lastError" :content="row.lastError">
              <span class="reg-pill" :class="healthClass(row.healthStatus)">
                <i class="dot" />{{ healthLabel(row.healthStatus) }}<span v-if="row.lastLatencyMs" class="mono"> {{ row.lastLatencyMs }}ms</span>
              </span>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="关联后端服务" min-width="170">
          <template #default="{ row }">
            <div class="svc-tags">
              <button
                v-for="svc in splitCsv(row.upstreamServices)"
                :key="svc"
                class="svc-link mono"
                @click="openService(svc, row.namespaceId)"
              >
                {{ svc }}
              </button>
              <span v-if="!splitCsv(row.upstreamServices).length" class="muted">-</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="190" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-if="canWrite" link type="primary" size="small" @click="probeOneFe(row)">探活</el-button>
              <el-button v-if="canWrite" link type="primary" size="small" @click="openFeEdit(row)">编辑</el-button>
              <el-switch
                v-if="canWrite"
                :model-value="row.enabled"
                size="small"
                @change="(v: any) => toggleFe(row, Boolean(v))"
              />
              <el-popconfirm v-if="canWrite" :title="`删除应用 ${row.appName}？`" @confirm="removeFe(row)">
                <template #reference>
                  <el-button link type="danger" size="small">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div v-else v-loading="loadingFe" class="fe-card-grid">
        <div v-for="row in filteredFe" :key="`${row.namespaceId}-${row.appCode}`" class="fe-card">
          <div class="fc-head">
            <div>
              <div class="fc-title">{{ row.appName }}</div>
              <div class="fc-sub mono">{{ row.appCode }} · {{ row.version }}</div>
            </div>
            <span class="reg-pill" :class="healthClass(row.healthStatus)">
              <i class="dot" />{{ healthLabel(row.healthStatus) }}
            </span>
          </div>
          <div class="fc-url mono">{{ row.entryUrl || '-' }}</div>
          <div class="svc-tags">
            <button
              v-for="svc in splitCsv(row.upstreamServices)"
              :key="svc"
              class="svc-link mono"
              @click="openService(svc, row.namespaceId)"
            >
              {{ svc }}
            </button>
          </div>
          <div class="fc-foot" v-if="canWrite">
            <el-button size="small" plain @click="probeOneFe(row)">探活</el-button>
            <el-button size="small" type="primary" plain @click="openFeEdit(row)">编辑</el-button>
          </div>
        </div>
      </div>
    </template>

    <!-- AI & MCP 资产 -->
    <template v-else>
      <el-table v-loading="loadingAi" :data="filteredAi" stripe>
        <el-table-column label="AI 资产" min-width="230">
          <template #default="{ row }">
            <div class="cell-main">
              <div class="cell-title-row">
                <span class="cell-title">{{ row.assetName }}</span>
                <span class="reg-pill violet mono" style="height: 20px; font-size: 10.5px">{{ row.assetType }}</span>
              </div>
              <span class="cell-sub mono">{{ row.assetCode }} · {{ row.namespaceId }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="接入端点" min-width="220">
          <template #default="{ row }">
            <span class="mono" style="font-size: 12.5px; color: var(--reg-ink-body)">{{ row.endpointUrl || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="能力" min-width="170">
          <template #default="{ row }">
            <div class="svc-tags">
              <span v-for="cap in parseCaps(row.capabilitiesJson).slice(0, 3)" :key="cap" class="cap-tag mono">{{ cap }}</span>
              <span v-if="row.toolCount" class="reg-pill info mono" style="height: 20px; font-size: 10.5px">{{ row.toolCount }} 工具</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="健康状态" width="130">
          <template #default="{ row }">
            <span class="reg-pill" :class="healthClass(row.healthStatus)">
              <i class="dot" />{{ healthLabel(row.healthStatus) }}<span v-if="row.lastLatencyMs" class="mono"> {{ row.lastLatencyMs }}ms</span>
            </span>
          </template>
        </el-table-column>
        <el-table-column label="关联微服务" min-width="160">
          <template #default="{ row }">
            <div class="svc-tags">
              <button
                v-for="svc in splitCsv(row.upstreamServices)"
                :key="svc"
                class="svc-link mono"
                @click="openService(svc, row.namespaceId)"
              >
                {{ svc }}
              </button>
              <span v-if="!splitCsv(row.upstreamServices).length" class="muted">-</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="155" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-if="canWrite" link type="primary" size="small" @click="probeOneAi(row)">探活</el-button>
              <el-button v-if="canWrite" link type="primary" size="small" @click="openAiEdit(row)">编辑</el-button>
              <el-popconfirm v-if="canWrite" :title="`删除资产 ${row.assetName}？`" @confirm="removeAi(row)">
                <template #reference>
                  <el-button link type="danger" size="small">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <!-- 前端应用编辑弹窗 -->
    <el-dialog v-model="feVisible" :title="feForm.isEdit ? '编辑前端应用' : '注册前端应用'" width="560px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <div class="form-2col">
          <el-form-item label="应用标识 (appCode)">
            <el-input v-model="feForm.appCode" :disabled="feForm.isEdit" placeholder="如：app-ops" />
          </el-form-item>
          <el-form-item label="应用名称">
            <el-input v-model="feForm.appName" placeholder="如：运维平台" />
          </el-form-item>
        </div>
        <div class="form-2col">
          <el-form-item label="形态">
            <el-select v-model="feForm.appType" style="width: 100%">
              <el-option label="微前端子应用" value="QIANKUN_MICRO_APP" />
              <el-option label="独立 Web" value="STANDALONE_WEB" />
              <el-option label="移动 H5" value="H5_APP" />
              <el-option label="小程序" value="MINIAPP" />
            </el-select>
          </el-form-item>
          <el-form-item label="正式版本">
            <el-input v-model="feForm.version" placeholder="v1.0.0" />
          </el-form-item>
        </div>
        <el-form-item label="入口地址 (entryUrl)">
          <el-input v-model="feForm.entryUrl" placeholder="https://..." />
        </el-form-item>
        <div class="form-2col">
          <el-form-item label="灰度版本（可选）">
            <el-input v-model="feForm.grayVersion" placeholder="v1.1.0-rc1" />
          </el-form-item>
          <el-form-item label="关联后端服务（逗号分隔）">
            <el-input v-model="feForm.upstreamServices" placeholder="dwl-system,dwl-auth" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="feVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFe" @click="saveFe">保存</el-button>
      </template>
    </el-dialog>

    <!-- AI 资产编辑弹窗 -->
    <el-dialog v-model="aiVisible" :title="aiForm.isEdit ? '编辑 AI 资产' : '注册 AI / MCP 资产'" width="560px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <div class="form-2col">
          <el-form-item label="资产编码">
            <el-input v-model="aiForm.assetCode" :disabled="aiForm.isEdit" placeholder="如：dwl-ai-builtin-mcp" />
          </el-form-item>
          <el-form-item label="资产名称">
            <el-input v-model="aiForm.assetName" placeholder="如：AI 平台内置 MCP" />
          </el-form-item>
        </div>
        <div class="form-2col">
          <el-form-item label="资产类型">
            <el-select v-model="aiForm.assetType" style="width: 100%">
              <el-option label="MCP HTTP" value="MCP_HTTP" />
              <el-option label="MCP SSE" value="MCP_SSE" />
              <el-option label="MCP Server" value="MCP_SERVER" />
              <el-option label="A2A Agent" value="A2A_AGENT" />
              <el-option label="模型端点" value="MODEL_ENDPOINT" />
              <el-option label="LLM 模型" value="LLM_MODEL" />
            </el-select>
          </el-form-item>
          <el-form-item label="版本">
            <el-input v-model="aiForm.version" placeholder="v1.0.0" />
          </el-form-item>
        </div>
        <el-form-item label="接入端点 (endpointUrl)">
          <el-input v-model="aiForm.endpointUrl" placeholder="http://dwl-ai:48100/mcp" />
        </el-form-item>
        <div class="form-2col">
          <el-form-item label="能力标签（逗号或 JSON 数组）">
            <el-input v-model="aiForm.capabilities" placeholder="chat,rag,workflow" />
          </el-form-item>
          <el-form-item label="关联微服务（逗号分隔）">
            <el-input v-model="aiForm.upstreamServices" placeholder="dwl-ai" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="aiVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingAi" @click="saveAi">保存</el-button>
      </template>
    </el-dialog>

    <!-- Manifest 预览弹窗 -->
    <el-dialog v-model="manifestVisible" title="前端动态 Manifest 预览" width="640px" align-center append-to-body destroy-on-close>
      <pre class="manifest-pre mono">{{ manifestJson }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { registryApi, type AiAssetItem, type FrontendAppItem } from '../api/registry'

const props = defineProps<{
  globalNs: string
  initialSubTab?: string
  initialKeyword?: string
  canWrite: boolean
  refreshTick?: number
}>()

const emit = defineEmits<{
  (e: 'open-service', payload: { serviceName: string; namespaceId: string }): void
}>()

const subTab = ref<'frontend' | 'ai'>(props.initialSubTab === 'ai' ? 'ai' : 'frontend')
const feView = ref<'table' | 'cards'>('table')
const feKeyword = ref(props.initialKeyword || '')
const aiKeyword = ref('')
const aiTypeFilter = ref('')

const loadingFe = ref(false)
const loadingAi = ref(false)
const probingFe = ref(false)
const probingAi = ref(false)
const frontendApps = ref<FrontendAppItem[]>([])
const aiAssets = ref<AiAssetItem[]>([])

const feVisible = ref(false)
const savingFe = ref(false)
const feForm = reactive({
  isEdit: false,
  namespaceId: 'prod',
  appCode: '',
  appName: '',
  appType: 'QIANKUN_MICRO_APP' as FrontendAppItem['appType'],
  entryUrl: '',
  version: 'v1.0.0',
  grayVersion: '',
  upstreamServices: '',
})

const aiVisible = ref(false)
const savingAi = ref(false)
const aiForm = reactive({
  isEdit: false,
  namespaceId: 'prod',
  assetCode: '',
  assetName: '',
  assetType: 'MCP_HTTP',
  endpointUrl: '',
  version: 'v1.0.0',
  capabilities: '',
  upstreamServices: '',
})

const manifestVisible = ref(false)
const manifestJson = ref('[]')

const filteredFe = computed(() => {
  const kw = feKeyword.value.trim().toLowerCase()
  return frontendApps.value.filter(a => !kw || a.appName.toLowerCase().includes(kw) || a.appCode.toLowerCase().includes(kw))
})

const filteredAi = computed(() => {
  const kw = aiKeyword.value.trim().toLowerCase()
  return aiAssets.value.filter(a => {
    if (aiTypeFilter.value && !String(a.assetType || '').includes(aiTypeFilter.value)) return false
    if (kw && !`${a.assetCode} ${a.assetName} ${a.capabilitiesJson}`.toLowerCase().includes(kw)) return false
    return true
  })
})

watch(() => props.globalNs, loadAll)
watch(() => props.initialSubTab, (v) => { if (v === 'ai' || v === 'frontend') subTab.value = v })
watch(() => props.refreshTick, loadAll)

async function loadAll() {
  loadingFe.value = true
  loadingAi.value = true
  try {
    const [fe, ai] = await Promise.all([
      registryApi.listFrontendApps(props.globalNs, '', ''),
      registryApi.listAiAssets(props.globalNs, '', '', ''),
    ])
    frontendApps.value = fe
    aiAssets.value = ai
  } catch (e: any) {
    ElMessage.error(e?.message || '加载应用与 AI 资产失败')
  } finally {
    loadingFe.value = false
    loadingAi.value = false
  }
}

function splitCsv(raw?: string) {
  if (!raw) return []
  return raw.split(/[,;\s]+/).map(s => s.trim()).filter(Boolean)
}

function parseCaps(raw?: string): string[] {
  if (!raw) return []
  try {
    const parsed = JSON.parse(raw)
    if (Array.isArray(parsed)) return parsed.map(String)
  } catch {}
  return splitCsv(raw)
}

function openService(serviceName: string, namespaceId: string) {
  emit('open-service', { serviceName, namespaceId: namespaceId || props.globalNs || 'prod' })
}

function feTypeLabel(t: string) {
  return t === 'QIANKUN_MICRO_APP' ? '微前端' : t === 'STANDALONE_WEB' ? '独立 Web' : t === 'H5_APP' ? '移动 H5' : '小程序'
}
function feTypeClass(t: string) {
  return t === 'QIANKUN_MICRO_APP' ? 'violet' : t === 'STANDALONE_WEB' ? 'cyan' : 'green'
}
function healthClass(s: string) {
  return s === 'HEALTHY' ? 'ok' : s === 'DEGRADED' ? 'warn' : s === 'DOWN' ? 'err' : 'neutral'
}
function healthLabel(s: string) {
  return s === 'HEALTHY' ? '健康' : s === 'DEGRADED' ? '降级' : s === 'DOWN' ? '异常' : '未知'
}

async function openManifest() {
  try {
    const data = await registryApi.previewFrontendManifest(props.globalNs || 'prod', '', '')
    manifestJson.value = JSON.stringify(data, null, 2)
    manifestVisible.value = true
  } catch (e: any) {
    ElMessage.error(e?.message || '获取 Manifest 失败')
  }
}

function openFeEdit(row: FrontendAppItem | null) {
  feForm.isEdit = Boolean(row)
  feForm.namespaceId = row?.namespaceId || props.globalNs || 'prod'
  feForm.appCode = row?.appCode || ''
  feForm.appName = row?.appName || ''
  feForm.appType = row?.appType || 'QIANKUN_MICRO_APP'
  feForm.entryUrl = row?.entryUrl || ''
  feForm.version = row?.version || 'v1.0.0'
  feForm.grayVersion = row?.grayVersion || ''
  feForm.upstreamServices = row?.upstreamServices || ''
  feVisible.value = true
}

async function saveFe() {
  if (!feForm.appCode.trim() || !feForm.appName.trim()) {
    ElMessage.warning('请填写应用标识与名称')
    return
  }
  savingFe.value = true
  try {
    await registryApi.upsertFrontendApp({
      namespaceId: feForm.namespaceId,
      appCode: feForm.appCode.trim(),
      appName: feForm.appName.trim(),
      appType: feForm.appType,
      entryUrl: feForm.entryUrl.trim(),
      version: feForm.version.trim(),
      grayVersion: feForm.grayVersion.trim(),
      upstreamServices: feForm.upstreamServices.trim(),
      enabled: true,
    })
    feVisible.value = false
    ElMessage.success('前端应用已保存')
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingFe.value = false
  }
}

async function toggleFe(row: FrontendAppItem, enabled: boolean) {
  try {
    await registryApi.toggleFrontendApp(row.namespaceId, row.appCode, enabled)
    ElMessage.success(enabled ? '已启用接流' : '已停用')
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '切换失败')
  }
}

async function probeOneFe(row: FrontendAppItem) {
  try {
    await registryApi.probeFrontendApp(row.namespaceId, row.appCode)
    ElMessage.success(`已完成探活：${row.appName}`)
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '探活失败')
  }
}

async function probeAllFe() {
  probingFe.value = true
  try {
    const res = await registryApi.probeAllFrontendApps(props.globalNs)
    ElMessage.success(`探活完成：${res.healthy}/${res.checked} 健康`)
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '全量探活失败')
  } finally {
    probingFe.value = false
  }
}

async function removeFe(row: FrontendAppItem) {
  try {
    await registryApi.deleteFrontendApp(row.namespaceId, row.appCode)
    ElMessage.success('已删除')
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

function openAiEdit(row: AiAssetItem | null) {
  aiForm.isEdit = Boolean(row)
  aiForm.namespaceId = row?.namespaceId || props.globalNs || 'prod'
  aiForm.assetCode = row?.assetCode || ''
  aiForm.assetName = row?.assetName || ''
  aiForm.assetType = row?.assetType || 'MCP_HTTP'
  aiForm.endpointUrl = row?.endpointUrl || ''
  aiForm.version = row?.version || 'v1.0.0'
  aiForm.capabilities = parseCaps(row?.capabilitiesJson).join(',')
  aiForm.upstreamServices = row?.upstreamServices || ''
  aiVisible.value = true
}

async function saveAi() {
  if (!aiForm.assetCode.trim() || !aiForm.assetName.trim()) {
    ElMessage.warning('请填写资产编码与名称')
    return
  }
  const caps = splitCsv(aiForm.capabilities)
  savingAi.value = true
  try {
    await registryApi.saveAiAsset({
      namespaceId: aiForm.namespaceId,
      assetCode: aiForm.assetCode.trim(),
      assetName: aiForm.assetName.trim(),
      assetType: aiForm.assetType,
      endpointUrl: aiForm.endpointUrl.trim(),
      version: aiForm.version.trim(),
      capabilitiesJson: JSON.stringify(caps),
      upstreamServices: aiForm.upstreamServices.trim(),
      enabled: true,
    })
    aiVisible.value = false
    ElMessage.success('AI 资产已保存')
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingAi.value = false
  }
}

async function probeOneAi(row: AiAssetItem) {
  try {
    await registryApi.probeAiAsset(row.namespaceId, row.assetCode)
    ElMessage.success(`已探活：${row.assetName}`)
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '探活失败')
  }
}

async function probeAllAi() {
  probingAi.value = true
  try {
    const res = await registryApi.probeAllAiAssets(props.globalNs || 'prod')
    ElMessage.success(`已完成 ${res.probed} 项 AI 资产探活`)
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '探活失败')
  } finally {
    probingAi.value = false
  }
}

async function removeAi(row: AiAssetItem) {
  try {
    await registryApi.deleteAiAsset(row.namespaceId, row.assetCode)
    ElMessage.success('已删除')
    await loadAll()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

onMounted(loadAll)
</script>

<style scoped lang="scss">
.apps-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.apps-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.svc-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.svc-link {
  border: 1px solid var(--reg-line);
  border-radius: 999px;
  background: var(--reg-sunken);
  color: var(--reg-brand-deep);
  padding: 2px 8px;
  font-size: 11.5px;
  cursor: pointer;
  &:hover {
    border-color: var(--reg-brand-accent);
    background: var(--reg-brand-wash);
  }
}
.cap-tag {
  background: var(--reg-sunken);
  color: var(--reg-ink-body);
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 11px;
}
.fe-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 14px;
}
.fe-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 15px 16px;
  border: 1px solid var(--reg-line);
  border-radius: 13px;
  background: var(--reg-surface);
}
.fc-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 8px;
}
.fc-title { font-weight: 700; font-size: 14px; color: var(--reg-ink); }
.fc-sub { font-size: 11.5px; color: var(--reg-ink-mute); margin-top: 2px; }
.fc-url { font-size: 12px; color: var(--reg-ink-body); word-break: break-all; }
.fc-foot { display: flex; justify-content: flex-end; gap: 8px; margin-top: auto; }
.form-2col { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.manifest-pre {
  max-height: 460px;
  overflow: auto;
  padding: 14px;
  background: #0f172a;
  color: #e2e8f0;
  border-radius: 10px;
  font-size: 12px;
}
.muted { color: var(--reg-ink-mute); }
</style>
