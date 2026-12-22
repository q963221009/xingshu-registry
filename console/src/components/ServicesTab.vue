<template>
  <div class="reg-card">
    <!-- 顶部状态摘要过滤带 -->
    <div class="stat-strip">
      <button class="stat-chip" :class="{ active: statusFilter === 'ALL' }" @click="statusFilter = 'ALL'; page = 1">
        <span class="chip-dot blue" />全部服务<span class="chip-count">{{ services.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: statusFilter === 'HEALTHY' }" @click="statusFilter = 'HEALTHY'; page = 1">
        <span class="chip-dot green" />全健康<span class="chip-count">{{ healthySvcCount }}</span>
      </button>
      <button class="stat-chip" :class="{ active: statusFilter === 'ABNORMAL' }" @click="statusFilter = 'ABNORMAL'; page = 1">
        <span class="chip-dot coral" />异常 / 无实例<span class="chip-count">{{ abnormalSvcCount }}</span>
      </button>
      <button class="stat-chip" :class="{ active: statusFilter === 'PROTECTED' }" @click="statusFilter = 'PROTECTED'; page = 1">
        <span class="chip-dot amber" />推空保护中<span class="chip-count">{{ protectedSvcCount }}</span>
      </button>
      <span class="strip-right mono">实例总计 {{ totalHealthyInst }} / {{ totalInst }} 健康</span>
    </div>

    <!-- 工具栏 -->
    <div class="list-toolbar">
      <div class="toolbar-filters">
        <el-select :model-value="globalNs" style="width: 150px" @change="onNsChange">
          <el-option label="全部命名空间" value="" />
          <el-option
            v-for="item in namespaces"
            :key="item.namespaceId"
            :label="item.namespaceName"
            :value="item.namespaceId"
          />
        </el-select>
        <el-select v-model="groupFilter" style="width: 155px" placeholder="全部分组" clearable @change="page = 1">
          <el-option label="全部分组" value="" />
          <el-option v-for="g in groupOptions" :key="g" :label="g" :value="g" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="实时搜索服务名、分组..."
          clearable
          style="width: 240px"
          @input="page = 1"
          @keyup.enter="loadServices"
          @clear="loadServices"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <div class="toolbar-actions">
        <el-button @click="exportServicesJson">导出拓扑 JSON</el-button>
        <el-button type="primary" :loading="loading" @click="loadServices">刷新列表</el-button>
      </div>
    </div>

    <!-- 主服务表格（支持行内直接展开实例，无需频繁弹窗） -->
    <el-table
      v-loading="loading"
      :data="pagedServices"
      row-key="serviceKey"
      :expand-row-keys="expandedKeys"
      stripe
      @expand-change="onExpandChange"
    >
      <el-table-column type="expand" width="42">
        <template #default="{ row }">
          <div class="expand-panel" v-loading="expandLoading[row.serviceKey]">
            <div class="expand-head">
              <div class="expand-meta mono">
                <strong>{{ row.serviceName }}</strong>
                <span>实例数 {{ expandSnapshots[row.serviceKey]?.instances?.length ?? row.totalCount }}</span>
                <span>版本 r{{ expandSnapshots[row.serviceKey]?.revision ?? row.revision }}</span>
              </div>
              <div class="expand-acts">
                <el-button size="small" @click="loadExpandSnapshot(row)">刷新实例</el-button>
                <el-button size="small" type="primary" plain @click="openInstances(row)">批量治理 / 全屏视图</el-button>
              </div>
            </div>

            <div v-if="!expandSnapshots[row.serviceKey]?.instances?.length" class="expand-empty">
              当前服务暂无在线实例
            </div>
            <div v-else class="inline-inst-grid">
              <div
                v-for="inst in expandSnapshots[row.serviceKey].instances"
                :key="inst.instanceId"
                class="inst-card"
                :class="{ offline: !inst.enabled || !inst.healthy }"
              >
                <div class="ic-top">
                  <div class="ic-addr mono">
                    <span>{{ inst.ip }}:{{ inst.port }}</span>
                    <button class="copy-mini always" title="复制地址" @click="copyText(`${inst.ip}:${inst.port}`, '已复制实例地址')">
                      <el-icon size="13"><CopyDocument /></el-icon>
                    </button>
                  </div>
                  <span class="reg-pill" :class="inst.healthy ? (inst.enabled ? 'ok' : 'warn') : 'err'">
                    <i class="dot" />{{ !inst.healthy ? '异常' : inst.enabled ? '健康接流' : '已摘流' }}
                  </span>
                </div>
                <div class="ic-meta mono">
                  <span>集群 {{ inst.clusterName || 'DEFAULT' }}</span>
                  <span>权重 {{ inst.weight }}</span>
                  <span>心跳 {{ formatRelativeMs(inst.lastBeatMs) }}</span>
                  <span v-if="inst.ownerNodeId" :title="inst.ownerNodeId">属主 {{ shortNode(inst.ownerNodeId) }}</span>
                </div>
                <div class="ic-foot">
                  <el-switch
                    v-if="canWrite"
                    :model-value="inst.enabled"
                    size="small"
                    inline-prompt
                    active-text="上线"
                    inactive-text="摘流"
                    @change="(val: any) => toggleEnable(inst, Boolean(val), row)"
                  />
                  <div class="ic-btns">
                    <el-button link type="primary" size="small" @click="openMetadata(inst, row)">
                      元数据 ({{ Object.keys(inst.metadata || {}).length }})
                    </el-button>
                    <el-popconfirm v-if="canWrite" title="确认强制摘除此实例？" @confirm="evict(inst, row)">
                      <template #reference>
                        <el-button link type="danger" size="small">强摘</el-button>
                      </template>
                    </el-popconfirm>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="serviceName" label="服务名称 / 分组" min-width="230" sortable>
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-title mono">{{ row.serviceName }}</span>
              <button class="copy-mini" title="复制服务名" @click.stop="copyText(row.serviceName, '已复制服务名')">
                <el-icon size="13"><CopyDocument /></el-icon>
              </button>
            </div>
            <span class="cell-sub mono">{{ row.groupName }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="namespaceId" label="命名空间" width="115">
        <template #default="{ row }"><span class="reg-pill info mono">{{ row.namespaceId }}</span></template>
      </el-table-column>

      <el-table-column prop="healthyCount" label="健康实例比例" width="175" sortable>
        <template #default="{ row }">
          <div class="health-bar-cell">
            <div class="hb-top mono">
              <span>{{ row.healthyCount }} / {{ row.totalCount }}</span>
              <span :style="{ color: healthColor(row) }">{{ healthPct(row) }}%</span>
            </div>
            <div class="hb-track">
              <div class="hb-fill" :class="healthTone(row)" :style="{ width: healthPct(row) + '%' }" />
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="推空保护" width="145" align="center">
        <template #default="{ row }">
          <span class="mono" style="font-weight: 600">{{ Math.round(row.protectThreshold * 100) }}%</span>
          <span v-if="row.protectTriggered" class="reg-pill err" style="margin-left: 6px"><i class="dot" />保护中</span>
        </template>
      </el-table-column>

      <el-table-column prop="revision" label="版本 / 最近变更" width="160" align="right" sortable>
        <template #default="{ row }">
          <div class="cell-main" style="align-items: flex-end">
            <span class="mono" style="font-weight: 700; font-size: 13px">r{{ row.revision }}</span>
            <span class="cell-sub mono">{{ formatRelativeMs(row.updatedAtMs) }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="运维操作" width="170" fixed="right" align="right">
        <template #default="{ row }">
          <div class="row-actions">
            <el-button link type="primary" @click="openInstances(row)">实例治理</el-button>
            <el-button v-if="canWrite" link type="primary" @click="openThreshold(row)">保护阈值</el-button>
          </div>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="当前筛选条件下暂无注册微服务" :image-size="64" />
      </template>
    </el-table>

    <!-- 底部分页条 -->
    <div class="table-footer">
      <span class="footer-meta mono">共 {{ filteredServices.length }} 个服务（全部 {{ services.length }}）· 点击行左侧箭头可原地展开实例</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="filteredServices.length"
        :page-sizes="[10, 20, 50, 100]"
        layout="sizes, prev, pager, next"
        size="small"
        background
      />
    </div>

    <!-- 居中模态框：实例全量治理与批量摘流/调权 -->
    <el-dialog
      v-model="instVisible"
      :title="`实例治理 · ${activeSvc?.serviceName || ''}`"
      width="980px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="inst-meta-bar mono" v-if="snapshot">
        <span>空间 {{ snapshot.namespaceId }}</span>
        <span>分组 {{ snapshot.groupName }}</span>
        <span>快照 r{{ snapshot.revision }}</span>
        <span>健康 {{ snapshot.healthyCount }}/{{ snapshot.totalCount }}</span>
        <div style="margin-left: auto; display: flex; gap: 8px">
          <el-button v-if="canWrite && selectedInstIds.length" size="small" type="success" plain @click="batchSetEnabled(true)">
            批量上线 ({{ selectedInstIds.length }})
          </el-button>
          <el-button v-if="canWrite && selectedInstIds.length" size="small" type="warning" plain @click="batchSetEnabled(false)">
            批量摘流 ({{ selectedInstIds.length }})
          </el-button>
          <el-button size="small" @click="reloadActiveInstances">刷新实例</el-button>
        </div>
      </div>

      <el-table
        v-loading="instLoading"
        :data="snapshot?.instances || []"
        max-height="440"
        stripe
        @selection-change="(rows: InstanceItem[]) => (selectedInstIds = rows.map((r) => r.instanceId))"
      >
        <el-table-column v-if="canWrite" type="selection" width="44" />
        <el-table-column label="实例地址 / 集群" min-width="200">
          <template #default="{ row }">
            <div class="cell-main">
              <div class="cell-title-row">
                <span class="cell-title mono">{{ row.ip }}:{{ row.port }}</span>
                <button class="copy-mini" title="复制地址" @click="copyText(`${row.ip}:${row.port}`, '已复制地址')">
                  <el-icon size="13"><CopyDocument /></el-icon>
                </button>
              </div>
              <span class="cell-sub mono">{{ row.clusterName || 'DEFAULT' }} · {{ row.ephemeral ? '临时实例' : '持久实例' }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="健康态 / 心跳" width="145">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="reg-pill" :class="row.healthy ? 'ok' : 'err'" style="width: fit-content">
                <i class="dot" />{{ row.healthy ? '健康' : '异常' }}
              </span>
              <span class="cell-sub mono">{{ formatRelativeMs(row.lastBeatMs) }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="接流开关" width="96">
          <template #default="{ row }">
            <el-switch
              :model-value="row.enabled"
              :disabled="!canWrite"
              active-text="上线"
              inactive-text="摘流"
              inline-prompt
              @change="(val: any) => toggleEnable(row, Boolean(val))"
            />
          </template>
        </el-table-column>
        <el-table-column label="流量权重" width="138">
          <template #default="{ row }">
            <el-input-number
              :model-value="row.weight"
              :disabled="!canWrite"
              :min="0"
              :max="100"
              :step="0.5"
              size="small"
              style="width: 112px"
              @change="(val: any) => changeWeight(row, Number(val))"
            />
          </template>
        </el-table-column>
        <el-table-column label="属主节点" width="145" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.ownerNodeId || '-' }}</span></template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" @click="openMetadata(row)">
                元数据({{ Object.keys(row.metadata || {}).length }})
              </el-button>
              <el-popconfirm v-if="canWrite" title="确认强制摘除此实例？" @confirm="evict(row)">
                <template #reference>
                  <el-button link type="danger">强摘</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 居中模态框：实例元数据 KV 在线编辑（灰度标签/版本/机房） -->
    <el-dialog
      v-model="metaVisible"
      :title="`实例元数据 · ${metaTarget ? `${metaTarget.ip}:${metaTarget.port}` : ''}`"
      width="560px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="meta-kv-list">
        <div v-for="(pair, idx) in metaRows" :key="idx" class="meta-kv-row">
          <el-input v-model="pair.k" :disabled="!canWrite" placeholder="键（如 canary / zone / version）" class="mono" />
          <el-input v-model="pair.v" :disabled="!canWrite" placeholder="值" class="mono" />
          <el-button v-if="canWrite" type="danger" plain size="small" @click="metaRows.splice(idx, 1)">删除</el-button>
        </div>
        <el-empty v-if="!metaRows.length" description="暂无自定义元数据标签" :image-size="46" />
      </div>
      <el-button v-if="canWrite" plain size="small" style="margin-top: 10px" @click="metaRows.push({ k: '', v: '' })">
        + 新增元数据键值
      </el-button>
      <template #footer>
        <el-button @click="metaVisible = false">关闭</el-button>
        <el-button v-if="canWrite" type="primary" :loading="savingMeta" @click="saveMetadata">保存并广播生效</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：保护阈值设置 -->
    <el-dialog
      v-model="thresholdVisible"
      title="调整推空保护阈值"
      width="440px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <p style="margin: 0 0 16px; color: var(--reg-ink-body); line-height: 1.6">
        当 <strong class="mono">{{ thresholdForm.serviceName }}</strong> 健康实例占比低于该阈值时，自动进入 Fail-Open 保护态，返回全量启用实例防止误推空雪崩。
      </p>
      <el-slider v-model="thresholdForm.pct" :min="0" :max="100" show-input />
      <template #footer>
        <el-button @click="thresholdVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingThreshold" @click="saveThreshold">保存保护阈值</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { CopyDocument, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type InstanceItem,
  type NamespaceItem,
  type ServiceSnapshot,
  type ServiceSummary,
} from '../api/registry'
import { copyText, downloadFile, formatRelativeMs } from '../utils/diff'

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
const groupFilter = ref('')
const statusFilter = ref<'ALL' | 'HEALTHY' | 'ABNORMAL' | 'PROTECTED'>('ALL')
const loading = ref(false)
const services = ref<ServiceSummary[]>([])
const page = ref(1)
const pageSize = ref(20)

const expandedKeys = ref<string[]>([])
const expandLoading = reactive<Record<string, boolean>>({})
const expandSnapshots = reactive<Record<string, ServiceSnapshot>>({})

const instVisible = ref(false)
const instLoading = ref(false)
const activeSvc = ref<ServiceSummary | null>(null)
const snapshot = ref<ServiceSnapshot | null>(null)
const selectedInstIds = ref<string[]>([])

const metaVisible = ref(false)
const savingMeta = ref(false)
const metaTarget = ref<InstanceItem | null>(null)
const metaParentSvc = ref<ServiceSummary | null>(null)
const metaRows = ref<Array<{ k: string; v: string }>>([])

const thresholdVisible = ref(false)
const savingThreshold = ref(false)
const thresholdForm = reactive({ namespaceId: 'public', groupName: 'DEFAULT_GROUP', serviceName: '', pct: 30 })

const healthySvcCount = computed(() => services.value.filter((s) => s.totalCount > 0 && s.healthyCount === s.totalCount).length)
const abnormalSvcCount = computed(() => services.value.filter((s) => s.totalCount === 0 || s.healthyCount < s.totalCount).length)
const protectedSvcCount = computed(() => services.value.filter((s) => s.protectTriggered).length)
const totalInst = computed(() => services.value.reduce((acc, s) => acc + (s.totalCount || 0), 0))
const totalHealthyInst = computed(() => services.value.reduce((acc, s) => acc + (s.healthyCount || 0), 0))
const groupOptions = computed(() => Array.from(new Set(services.value.map((s) => s.groupName).filter(Boolean))).sort())

const filteredServices = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return services.value.filter((s) => {
    if (groupFilter.value && s.groupName !== groupFilter.value) return false
    if (statusFilter.value === 'HEALTHY' && !(s.totalCount > 0 && s.healthyCount === s.totalCount)) return false
    if (statusFilter.value === 'ABNORMAL' && !(s.totalCount === 0 || s.healthyCount < s.totalCount)) return false
    if (statusFilter.value === 'PROTECTED' && !s.protectTriggered) return false
    if (kw && !s.serviceName.toLowerCase().includes(kw) && !s.groupName.toLowerCase().includes(kw)) return false
    return true
  })
})

const pagedServices = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredServices.value.slice(start, start + pageSize.value)
})

function healthPct(row: ServiceSummary) {
  if (!row.totalCount) return 0
  return Math.round((row.healthyCount / row.totalCount) * 100)
}
function healthTone(row: ServiceSummary) {
  const p = healthPct(row)
  return p === 100 ? 'ok' : p > 0 ? 'warn' : 'err'
}
function healthColor(row: ServiceSummary) {
  const t = healthTone(row)
  return t === 'ok' ? '#006e37' : t === 'warn' ? '#8a5a00' : '#a81b29'
}
function shortNode(id: string) {
  return id.length > 18 ? id.slice(-14) : id
}

function onNsChange(v: string) {
  emit('update:globalNs', v)
}

async function loadServices() {
  loading.value = true
  try {
    services.value = await registryApi.listServices(props.globalNs, '')
    page.value = 1
  } catch (e: any) {
    ElMessage.error(e?.message || '加载服务列表失败')
  } finally {
    loading.value = false
  }
}

async function onExpandChange(row: ServiceSummary, expandedRows: ServiceSummary[]) {
  expandedKeys.value = expandedRows.map((r) => r.serviceKey)
  if (expandedRows.some((r) => r.serviceKey === row.serviceKey)) {
    await loadExpandSnapshot(row)
  }
}

async function loadExpandSnapshot(row: ServiceSummary) {
  expandLoading[row.serviceKey] = true
  try {
    expandSnapshots[row.serviceKey] = await registryApi.listInstances(row.namespaceId, row.groupName, row.serviceName)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载实例失败')
  } finally {
    expandLoading[row.serviceKey] = false
  }
}

async function openInstances(row: ServiceSummary) {
  activeSvc.value = row
  selectedInstIds.value = []
  instVisible.value = true
  await reloadActiveInstances()
}

async function reloadActiveInstances() {
  if (!activeSvc.value) return
  instLoading.value = true
  try {
    const snap = await registryApi.listInstances(
      activeSvc.value.namespaceId,
      activeSvc.value.groupName,
      activeSvc.value.serviceName
    )
    snapshot.value = snap
    expandSnapshots[activeSvc.value.serviceKey] = snap
  } catch (e: any) {
    ElMessage.error(e?.message || '加载实例详情失败')
  } finally {
    instLoading.value = false
  }
}

async function toggleEnable(inst: InstanceItem, enabled: boolean, expandRow?: ServiceSummary) {
  try {
    await registryApi.governInstance({
      namespaceId: inst.namespaceId,
      groupName: inst.groupName,
      serviceName: inst.serviceName,
      instanceId: inst.instanceId,
      enabled,
    })
    ElMessage.success(enabled ? '实例已恢复上线接流' : '实例已摘流下线')
    if (instVisible.value) await reloadActiveInstances()
    if (expandRow) await loadExpandSnapshot(expandRow)
    loadServices()
  } catch (e: any) {
    ElMessage.error(e?.message || '更新实例状态失败')
  }
}

async function batchSetEnabled(enabled: boolean) {
  if (!activeSvc.value || !selectedInstIds.value.length) return
  try {
    const res = await registryApi.batchGovernInstances({
      namespaceId: activeSvc.value.namespaceId,
      groupName: activeSvc.value.groupName,
      serviceName: activeSvc.value.serviceName,
      instanceIds: selectedInstIds.value,
      enabled,
    })
    ElMessage.success(enabled ? `已批量上线 ${res.updated} 个实例` : `已批量摘流 ${res.updated} 个实例`)
    selectedInstIds.value = []
    await reloadActiveInstances()
    loadServices()
  } catch (e: any) {
    ElMessage.error(e?.message || '批量操作失败')
  }
}

async function changeWeight(inst: InstanceItem, weight: number) {
  if (Number.isNaN(weight)) return
  try {
    await registryApi.governInstance({
      namespaceId: inst.namespaceId,
      groupName: inst.groupName,
      serviceName: inst.serviceName,
      instanceId: inst.instanceId,
      weight,
    })
    ElMessage.success(`已调整权重为 ${weight}`)
    await reloadActiveInstances()
  } catch (e: any) {
    ElMessage.error(e?.message || '调整权重失败')
  }
}

function openMetadata(inst: InstanceItem, parentRow?: ServiceSummary) {
  metaTarget.value = inst
  metaParentSvc.value = parentRow || activeSvc.value
  const entries = Object.entries(inst.metadata || {})
  metaRows.value = entries.map(([k, v]) => ({ k, v: String(v ?? '') }))
  metaVisible.value = true
}

async function saveMetadata() {
  if (!metaTarget.value) return
  const metadata: Record<string, string> = {}
  for (const r of metaRows.value) {
    const k = r.k.trim()
    if (k) metadata[k] = r.v.trim()
  }
  savingMeta.value = true
  try {
    await registryApi.governInstance({
      namespaceId: metaTarget.value.namespaceId,
      groupName: metaTarget.value.groupName,
      serviceName: metaTarget.value.serviceName,
      instanceId: metaTarget.value.instanceId,
      metadata,
    })
    ElMessage.success('实例元数据已更新并实时推送')
    metaVisible.value = false
    if (instVisible.value) await reloadActiveInstances()
    if (metaParentSvc.value && expandedKeys.value.includes(metaParentSvc.value.serviceKey)) {
      await loadExpandSnapshot(metaParentSvc.value)
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '更新元数据失败')
  } finally {
    savingMeta.value = false
  }
}

async function evict(inst: InstanceItem, expandRow?: ServiceSummary) {
  try {
    await registryApi.evictInstance(inst.namespaceId, inst.groupName, inst.serviceName, inst.instanceId)
    ElMessage.success('实例已强摘')
    if (instVisible.value) await reloadActiveInstances()
    if (expandRow) await loadExpandSnapshot(expandRow)
    loadServices()
  } catch (e: any) {
    ElMessage.error(e?.message || '强摘实例失败')
  }
}

function openThreshold(row: ServiceSummary) {
  thresholdForm.namespaceId = row.namespaceId
  thresholdForm.groupName = row.groupName
  thresholdForm.serviceName = row.serviceName
  thresholdForm.pct = Math.round(row.protectThreshold * 100)
  thresholdVisible.value = true
}

async function saveThreshold() {
  savingThreshold.value = true
  try {
    await registryApi.updateProtectThreshold({
      namespaceId: thresholdForm.namespaceId,
      groupName: thresholdForm.groupName,
      serviceName: thresholdForm.serviceName,
      threshold: thresholdForm.pct / 100,
    })
    ElMessage.success('保护阈值已生效')
    thresholdVisible.value = false
    loadServices()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存保护阈值失败')
  } finally {
    savingThreshold.value = false
  }
}

function exportServicesJson() {
  downloadFile(
    `dwl-registry-services-${props.globalNs || 'all'}.json`,
    JSON.stringify(filteredServices.value, null, 2)
  )
  ElMessage.success(`已导出 ${filteredServices.value.length} 项服务拓扑`)
}

watch(() => props.globalNs, loadServices)
watch(() => props.initialKeyword, (v) => {
  if (v !== undefined) keyword.value = v
})

onMounted(loadServices)
defineExpose({ reload: loadServices })
</script>

<style scoped lang="scss">
.strip-right {
  margin-left: auto;
  font-size: 12.5px;
  color: var(--reg-ink-mute);
}

.expand-panel {
  padding: 14px 18px;
  background: #f8fafd;
  border-top: 1px solid var(--reg-line);
  border-bottom: 1px solid var(--reg-line);
}

.expand-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

.expand-meta {
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: 12.5px;
  color: var(--reg-ink-body);
}

.expand-acts {
  display: flex;
  gap: 8px;
}

.expand-empty {
  padding: 16px;
  text-align: center;
  color: var(--reg-ink-mute);
  font-size: 13px;
}

.inline-inst-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(310px, 1fr));
  gap: 10px;
}

.inst-card {
  background: #ffffff;
  border: 1px solid var(--reg-line);
  border-radius: 11px;
  padding: 12px 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  &.offline {
    background: #fff9f9;
    border-color: rgba(190, 33, 50, 0.24);
  }
}

.ic-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.ic-addr {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  font-weight: 700;
  color: var(--reg-ink);
  .copy-mini.always { opacity: 0.72; &:hover { opacity: 1; } }
}

.ic-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}

.ic-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 6px;
  border-top: 1px dashed var(--reg-line);
}

.ic-btns {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.inst-meta-bar {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 10px 14px;
  margin-bottom: 14px;
  border-radius: 10px;
  background: var(--reg-sunken);
  font-size: 12.5px;
  color: var(--reg-ink-body);
  flex-wrap: wrap;
}

.meta-kv-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 300px;
  overflow-y: auto;
}

.meta-kv-row {
  display: grid;
  grid-template-columns: 1fr 1.2fr auto;
  gap: 8px;
  align-items: center;
}
</style>
