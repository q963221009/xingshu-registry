<template>
  <el-drawer
    :model-value="modelValue"
    size="760px"
    destroy-on-close
    append-to-body
    class="svc-ctx-drawer"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <template #header>
      <div class="drawer-head">
        <div class="head-top">
          <button v-if="historyStack.length" class="back-chip" @click="popService">
            <el-icon><ArrowLeft /></el-icon>
            返回 {{ historyStack[historyStack.length - 1] }}
          </button>
          <span class="reg-pill info mono">{{ activeNs }}</span>
          <span class="reg-pill" :class="healthTone">
            <i class="dot" :class="{ pulse: healthTone === 'ok' }" />
            {{ healthyCount }} / {{ totalCount }} 健康
          </span>
          <span v-if="ctx?.snapshot?.protectTriggered" class="reg-pill warn">推空保护中</span>
        </div>
        <div class="head-title-row">
          <h2 class="mono">{{ activeService }}</h2>
          <button class="copy-mini always" title="复制服务名" @click="copyText(activeService, '已复制服务名')">
            <el-icon><CopyDocument /></el-icon>
          </button>
          <div class="head-actions">
            <el-popover v-if="canWrite" trigger="click" width="230" placement="bottom">
              <template #reference>
                <el-button size="small" plain>保护阈值 {{ Math.round((ctx?.snapshot?.protectThreshold ?? 0.3) * 100) }}%</el-button>
              </template>
              <div style="display: flex; flex-direction: column; gap: 8px">
                <div style="font-size: 12px; color: var(--reg-ink-mute)">健康比例低于阈值时自动推空保护</div>
                <el-slider v-model="thresholdPct" :min="0" :max="100" :step="5" />
                <el-button size="small" type="primary" :loading="savingThreshold" @click="saveThreshold">保存阈值</el-button>
              </div>
            </el-popover>
            <el-button size="small" :loading="loading" @click="loadContext">刷新</el-button>
          </div>
        </div>
      </div>
    </template>

    <div v-loading="loading" class="drawer-body">
      <el-segmented v-model="activeTab" :options="tabOptions" block class="ctx-seg" />

      <!-- Tab 1: 实例治理 -->
      <div v-if="activeTab === 'instances'" class="ctx-pane">
        <div class="pane-bar">
          <span class="pane-hint">
            共 <strong class="mono">{{ totalCount }}</strong> 个实例 · 版本 <span class="mono">r{{ ctx?.snapshot?.revision ?? 0 }}</span>
          </span>
          <div v-if="canWrite && selectedIds.length" class="batch-inline">
            <span class="mono">已选 {{ selectedIds.length }}</span>
            <el-button size="small" type="success" plain @click="batchToggle(true)">批量上线</el-button>
            <el-button size="small" type="warning" plain @click="batchToggle(false)">批量摘流</el-button>
          </div>
        </div>

        <el-empty v-if="!instances.length" description="当前服务暂无在线实例" :image-size="64" />
        <div v-else class="inst-list">
          <div v-for="inst in instances" :key="inst.instanceId" class="inst-row" :class="{ muted: !inst.enabled || !inst.healthy }">
            <div class="ir-main">
              <div class="ir-addr">
                <el-checkbox
                  v-if="canWrite"
                  :model-value="selectedIds.includes(inst.instanceId)"
                  @change="(v: any) => toggleSelect(inst.instanceId, Boolean(v))"
                />
                <span class="mono addr-txt">{{ inst.ip }}:{{ inst.port }}</span>
                <button class="copy-mini always" title="复制地址" @click="copyText(`${inst.ip}:${inst.port}`, '已复制实例地址')">
                  <el-icon size="13"><CopyDocument /></el-icon>
                </button>
                <span class="reg-pill" :class="inst.healthy ? (inst.enabled ? 'ok' : 'warn') : 'err'">
                  <i class="dot" />{{ !inst.healthy ? '异常' : inst.enabled ? '接流中' : '已摘流' }}
                </span>
                <span v-if="inst.metadata?.lane" class="reg-pill violet mono">{{ inst.metadata.lane }}</span>
              </div>
              <div class="ir-meta mono">
                <span>集群 {{ inst.clusterName || 'DEFAULT' }}</span>
                <span>权重 {{ inst.weight }}</span>
                <span>心跳 {{ formatAgo(inst.lastBeatMs) }}</span>
                <span v-if="inst.ownerNodeId">节点 {{ inst.ownerNodeId.slice(-8) }}</span>
              </div>
            </div>
            <div class="ir-ops">
              <el-switch
                v-if="canWrite"
                :model-value="inst.enabled"
                size="small"
                inline-prompt
                active-text="上线"
                inactive-text="摘流"
                @change="(v: any) => toggleInstance(inst, Boolean(v))"
              />
              <el-button link type="primary" size="small" @click="openMetaDialog(inst)">权重/标签</el-button>
              <el-popconfirm v-if="canWrite" title="确认强制摘除此实例？" @confirm="evictInstance(inst)">
                <template #reference>
                  <el-button link type="danger" size="small">强摘</el-button>
                </template>
              </el-popconfirm>
            </div>
          </div>
        </div>
      </div>

      <!-- Tab 2: 关联配置 -->
      <div v-else-if="activeTab === 'configs'" class="ctx-pane">
        <div class="pane-bar">
          <span class="pane-hint">自动匹配以 <span class="mono">{{ activeService }}</span> 或公共前缀开头的配置</span>
          <el-button v-if="canWrite" size="small" type="primary" @click="quickCreateConfig">
            新建 {{ activeService }}-{{ activeNs }}.yml
          </el-button>
        </div>

        <el-empty v-if="!relatedConfigs.length" description="暂无与该服务匹配的配置项" :image-size="64">
          <el-button v-if="canWrite" type="primary" plain @click="quickCreateConfig">快速新建 {{ activeService }}-{{ activeNs }}.yml</el-button>
        </el-empty>
        <div v-else class="card-list">
          <div v-for="cfg in relatedConfigs" :key="`${cfg.groupName}/${cfg.dataId}`" class="mini-card">
            <div class="mc-info">
              <div class="mc-title-row">
                <span class="mono mc-title">{{ cfg.dataId }}</span>
                <span v-if="cfg.encrypted" class="reg-pill violet">加密</span>
                <span v-if="cfg.hasGray" class="reg-pill warn">灰度 · {{ cfg.grayName || 'canary' }}</span>
              </div>
              <div class="mc-sub mono">
                {{ cfg.groupName }} · v{{ cfg.revision }} · 监听 {{ cfg.watcherCount ?? 0 }}
                <span v-if="cfg.description"> · {{ cfg.description }}</span>
              </div>
            </div>
            <el-button size="small" type="primary" plain @click="openConfig(cfg)">
              {{ canWrite ? '查看 / 编辑' : '查看' }}
            </el-button>
          </div>
        </div>
      </div>

      <!-- Tab 3: 泳道路由 -->
      <div v-else-if="activeTab === 'routes'" class="ctx-pane">
        <div class="pane-bar">
          <span class="pane-hint">作用于 <span class="mono">{{ activeService }}</span> 的泳道路由、限流与熔断策略</span>
          <el-button v-if="canWrite" size="small" type="primary" @click="openPolicyForm(null)">新建策略</el-button>
        </div>

        <el-empty v-if="!trafficPolicies.length" description="当前服务暂无泳道路由或保护策略" :image-size="64" />
        <div v-else class="card-list">
          <div v-for="pol in trafficPolicies" :key="pol.policyCode" class="mini-card">
            <div class="mc-info">
              <div class="mc-title-row">
                <span class="mc-title">{{ pol.policyName }}</span>
                <span class="reg-pill" :class="pol.policyType === 'ROUTE' ? 'blue' : pol.policyType === 'RATE_LIMIT' ? 'warn' : 'err'">
                  {{ policyTypeLabel(pol.policyType) }}
                </span>
                <span class="mono mc-pri">P{{ pol.priority }}</span>
              </div>
              <div class="mc-sub mono">{{ summarizePolicy(pol) }}</div>
            </div>
            <div class="mc-ops">
              <el-switch
                v-if="canWrite"
                :model-value="pol.enabled"
                size="small"
                @change="(v: any) => togglePolicy(pol, Boolean(v))"
              />
              <el-button v-if="canWrite" link type="primary" size="small" @click="openPolicyForm(pol)">编辑</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认删除策略 ${pol.policyName}？`" @confirm="removePolicy(pol)">
                <template #reference>
                  <el-button link type="danger" size="small">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </div>
        </div>
      </div>

      <!-- Tab 4: 调用依赖与特性开关 -->
      <div v-else class="ctx-pane">
        <div class="sub-block">
          <div class="sub-title">上游调用方（{{ upstreamNodes.length }}）</div>
          <div v-if="!upstreamNodes.length" class="empty-line">暂未观测到上游调用方</div>
          <div v-else class="pill-wrap">
            <button
              v-for="n in upstreamNodes"
              :key="n.id"
              class="nav-pill"
              :class="{ clickable: n.plane === 'SERVICE' }"
              @click="onClickNeighbor(n)"
            >
              <span class="np-dot" :class="n.health === 'HEALTHY' || n.health === 'ACTIVE' ? 'ok' : 'bad'" />
              <span class="mono">{{ n.label }}</span>
            </button>
          </div>
        </div>

        <div class="sub-block">
          <div class="sub-title">下游依赖服务（{{ downstreamNodes.length }}）</div>
          <div v-if="!downstreamNodes.length" class="empty-line">暂无下游依赖</div>
          <div v-else class="pill-wrap">
            <button
              v-for="n in downstreamNodes"
              :key="n.id"
              class="nav-pill"
              :class="{ clickable: n.plane === 'SERVICE' }"
              @click="onClickNeighbor(n)"
            >
              <span class="np-dot" :class="n.health === 'HEALTHY' || n.health === 'ACTIVE' ? 'ok' : 'bad'" />
              <span class="mono">{{ n.label }}</span>
            </button>
          </div>
        </div>

        <div class="sub-block" v-if="traceEdges.length">
          <div class="sub-title">实测调用链指标</div>
          <el-table :data="traceEdges" size="small" border>
            <el-table-column label="方向" width="66">
              <template #default="{ row }">
                <span class="reg-pill" :class="row.direction === 'INBOUND' ? 'blue' : 'cyan'">
                  {{ row.direction === 'INBOUND' ? '入' : '出' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="链路" min-width="190">
              <template #default="{ row }">
                <span class="mono" style="font-size: 12px">{{ row.sourceService }} → {{ row.targetService }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="protocol" label="协议" width="70" />
            <el-table-column prop="calls" label="次数" width="72" align="right" />
            <el-table-column label="P95" width="76" align="right">
              <template #default="{ row }"><span class="mono">{{ Number(row.p95LatencyMs || 0).toFixed(0) }}ms</span></template>
            </el-table-column>
          </el-table>
        </div>

        <div class="sub-block">
          <div class="sub-title-row">
            <span class="sub-title">绑定特性开关（{{ featureFlags.length }}）</span>
            <el-button link type="primary" size="small" @click="emit('open-flags')">前往特性开关列表</el-button>
          </div>
          <div v-if="!featureFlags.length" class="empty-line">当前服务暂无绑定的特性开关</div>
          <div v-else class="card-list">
            <div v-for="fl in featureFlags" :key="fl.flagKey" class="mini-card">
              <div class="mc-info">
                <div class="mc-title-row">
                  <span class="mc-title">{{ fl.flagName }}</span>
                  <span class="mono mc-pri">{{ fl.flagKey }}</span>
                </div>
                <div class="flag-bar-row">
                  <div class="flag-track"><div class="flag-fill" :style="{ width: `${fl.rolloutPercent || 0}%` }" /></div>
                  <span class="mono">{{ fl.rolloutPercent || 0 }}%</span>
                </div>
              </div>
              <el-switch
                v-if="canWrite"
                :model-value="fl.enabled"
                size="small"
                @change="(v: any) => toggleFlag(fl, Boolean(v))"
              />
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 实例权重与标签弹窗 -->
    <el-dialog v-model="metaVisible" title="调整实例权重与标签" width="460px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="流量权重（0 ~ 100）">
          <el-input-number v-model="metaWeight" :min="0" :max="100" :step="0.5" style="width: 100%" />
        </el-form-item>
        <el-form-item label="元数据标签（每行 key=value，如 lane=canary）">
          <el-input v-model="metaText" type="textarea" :rows="6" class="mono-area" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="metaVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingMeta" @click="saveMeta">保存</el-button>
      </template>
    </el-dialog>

    <!-- 场景化泳道路由 / 限流 / 熔断编辑弹窗 -->
    <el-dialog v-model="policyVisible" :title="policyForm.isEdit ? '编辑流量策略' : '新建流量策略'" width="520px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <div class="form-2col">
          <el-form-item label="策略名称">
            <el-input v-model="policyForm.policyName" placeholder="例如：灰度泳道路由" />
          </el-form-item>
          <el-form-item label="策略编码">
            <el-input v-model="policyForm.policyCode" :disabled="policyForm.isEdit" placeholder="例如：canary-route" />
          </el-form-item>
        </div>
        <div class="form-2col">
          <el-form-item label="策略类型">
            <el-select v-model="policyForm.policyType" style="width: 100%">
              <el-option label="泳道 / 权重路由" value="ROUTE" />
              <el-option label="QPS 限流" value="RATE_LIMIT" />
              <el-option label="异常熔断" value="CIRCUIT_BREAKER" />
            </el-select>
          </el-form-item>
          <el-form-item label="优先级（越小越优先）">
            <el-input-number v-model="policyForm.priority" :min="1" :max="999" style="width: 100%" />
          </el-form-item>
        </div>

        <template v-if="policyForm.policyType === 'ROUTE'">
          <div class="form-2col">
            <el-form-item label="目标泳道名称">
              <el-input v-model="policyForm.targetLane" placeholder="如：canary" />
            </el-form-item>
            <el-form-item label="比例放量（0~100%）">
              <el-input-number v-model="policyForm.percentage" :min="0" :max="100" style="width: 100%" />
            </el-form-item>
          </div>
          <div class="form-2col">
            <el-form-item label="匹配请求头名（可选）">
              <el-input v-model="policyForm.headerName" placeholder="如：X-Tenant-Tier" />
            </el-form-item>
            <el-form-item label="匹配请求头值（可选）">
              <el-input v-model="policyForm.headerValue" placeholder="如：beta" />
            </el-form-item>
          </div>
        </template>

        <template v-else-if="policyForm.policyType === 'RATE_LIMIT'">
          <el-form-item label="单节点每秒请求上限（QPS）">
            <el-input-number v-model="policyForm.qps" :min="1" :max="1000000" style="width: 100%" />
          </el-form-item>
        </template>

        <template v-else>
          <div class="form-2col">
            <el-form-item label="错误率阈值（%）">
              <el-input-number v-model="policyForm.errorPct" :min="1" :max="100" style="width: 100%" />
            </el-form-item>
            <el-form-item label="熔断窗口（秒）">
              <el-input-number v-model="policyForm.windowSec" :min="5" :max="600" style="width: 100%" />
            </el-form-item>
          </div>
        </template>

        <el-collapse v-model="advJsonOpen" class="adv-collapse">
          <el-collapse-item title="高级：直接查看或编辑规则 JSON" name="json">
            <el-input v-model="policyForm.customJson" type="textarea" :rows="4" class="mono-area" placeholder="留空时自动由上方表单生成" />
          </el-collapse-item>
        </el-collapse>
      </el-form>
      <template #footer>
        <el-button @click="policyVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingPolicy" @click="savePolicy">保存策略</el-button>
      </template>
    </el-dialog>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ArrowLeft, CopyDocument } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type ConfigItem,
  type FeatureFlagItem,
  type InstanceItem,
  type ServiceContextPayload,
  type TopologyNode,
  type TrafficPolicyItem,
} from '../api/registry'

const props = defineProps<{
  modelValue: boolean
  serviceName: string
  namespaceId: string
  groupName?: string
  canWrite: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'open-config', payload: { namespaceId: string; groupName: string; dataId: string; isNew?: boolean }): void
  (e: 'open-flags'): void
  (e: 'switch-service', payload: { serviceName: string; namespaceId: string }): void
  (e: 'updated'): void
}>()

const loading = ref(false)
const activeTab = ref<'instances' | 'configs' | 'routes' | 'deps'>('instances')
const activeService = ref('')
const activeNs = ref('prod')
const historyStack = ref<string[]>([])
const ctx = ref<ServiceContextPayload | null>(null)
const selectedIds = ref<string[]>([])
const thresholdPct = ref(30)
const savingThreshold = ref(false)

const metaVisible = ref(false)
const metaTarget = ref<InstanceItem | null>(null)
const metaWeight = ref(1)
const metaText = ref('')
const savingMeta = ref(false)

const policyVisible = ref(false)
const savingPolicy = ref(false)
const advJsonOpen = ref<string[]>([])
const policyForm = reactive({
  isEdit: false,
  policyCode: '',
  policyName: '',
  policyType: 'ROUTE',
  priority: 10,
  targetLane: 'canary',
  percentage: 0,
  headerName: '',
  headerValue: '',
  qps: 200,
  errorPct: 50,
  windowSec: 30,
  customJson: '',
})

const instances = computed(() => ctx.value?.snapshot?.instances || [])
const totalCount = computed(() => ctx.value?.snapshot?.totalCount ?? instances.value.length)
const healthyCount = computed(() => ctx.value?.snapshot?.healthyCount ?? instances.value.filter(i => i.healthy && i.enabled).length)
const relatedConfigs = computed(() => ctx.value?.relatedConfigs || [])
const trafficPolicies = computed(() => ctx.value?.trafficPolicies || [])
const featureFlags = computed(() => ctx.value?.featureFlags || [])
const upstreamNodes = computed(() => ctx.value?.upstreamNodes || [])
const downstreamNodes = computed(() => ctx.value?.downstreamNodes || [])
const traceEdges = computed(() => ctx.value?.traceEdges || [])

const healthTone = computed(() => {
  if (totalCount.value === 0) return 'err'
  if (healthyCount.value === totalCount.value) return 'ok'
  return healthyCount.value > 0 ? 'warn' : 'err'
})

const tabOptions = computed(() => [
  { label: `实例 (${totalCount.value})`, value: 'instances' },
  { label: `关联配置 (${relatedConfigs.value.length})`, value: 'configs' },
  { label: `泳道路由 (${trafficPolicies.value.length})`, value: 'routes' },
  { label: `调用与开关 (${upstreamNodes.value.length + downstreamNodes.value.length})`, value: 'deps' },
])

watch(
  () => [props.modelValue, props.serviceName, props.namespaceId],
  ([open, svc, ns]) => {
    if (open && svc) {
      historyStack.value = []
      activeService.value = String(svc)
      activeNs.value = String(ns || 'prod')
      activeTab.value = 'instances'
      loadContext()
    }
  }
)

async function loadContext() {
  if (!activeService.value) return
  loading.value = true
  selectedIds.value = []
  try {
    const res = await registryApi.getServiceContext(activeNs.value, activeService.value, props.groupName || 'DEFAULT_GROUP')
    ctx.value = res
    thresholdPct.value = Math.round((res.snapshot?.protectThreshold ?? 0.3) * 100)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载服务上下文失败')
  } finally {
    loading.value = false
  }
}

function popService() {
  const prev = historyStack.value.pop()
  if (!prev) return
  activeService.value = prev
  emit('switch-service', { serviceName: prev, namespaceId: activeNs.value })
  loadContext()
}

function onClickNeighbor(node: TopologyNode) {
  if (node.plane !== 'SERVICE' || !node.label || node.label === activeService.value) return
  historyStack.value.push(activeService.value)
  activeService.value = node.label
  activeTab.value = 'instances'
  loadContext()
}

function toggleSelect(id: string, checked: boolean) {
  if (checked) {
    if (!selectedIds.value.includes(id)) selectedIds.value.push(id)
  } else {
    selectedIds.value = selectedIds.value.filter(x => x !== id)
  }
}

async function saveThreshold() {
  savingThreshold.value = true
  try {
    await registryApi.updateProtectThreshold({
      namespaceId: activeNs.value,
      groupName: props.groupName || 'DEFAULT_GROUP',
      serviceName: activeService.value,
      threshold: thresholdPct.value / 100,
    })
    ElMessage.success('推空保护阈值已更新')
    emit('updated')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '更新失败')
  } finally {
    savingThreshold.value = false
  }
}

async function toggleInstance(inst: InstanceItem, enabled: boolean) {
  try {
    await registryApi.governInstance({
      namespaceId: activeNs.value,
      groupName: inst.groupName,
      serviceName: activeService.value,
      instanceId: inst.instanceId,
      enabled,
    })
    ElMessage.success(enabled ? '实例已恢复接流' : '实例已摘流')
    emit('updated')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  }
}

async function batchToggle(enabled: boolean) {
  try {
    await registryApi.batchGovernInstances({
      namespaceId: activeNs.value,
      groupName: props.groupName || 'DEFAULT_GROUP',
      serviceName: activeService.value,
      instanceIds: selectedIds.value,
      enabled,
    })
    ElMessage.success(`已批量${enabled ? '上线' : '摘流'} ${selectedIds.value.length} 个实例`)
    emit('updated')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '批量操作失败')
  }
}

async function evictInstance(inst: InstanceItem) {
  try {
    await registryApi.evictInstance(activeNs.value, inst.groupName, activeService.value, inst.instanceId)
    ElMessage.success('实例已强摘')
    emit('updated')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '强摘失败')
  }
}

function openMetaDialog(inst: InstanceItem) {
  metaTarget.value = inst
  metaWeight.value = inst.weight ?? 1
  metaText.value = Object.entries(inst.metadata || {}).map(([k, v]) => `${k}=${v}`).join('\n')
  metaVisible.value = true
}

async function saveMeta() {
  if (!metaTarget.value) return
  const metadata: Record<string, string> = {}
  for (const line of metaText.value.split('\n')) {
    const trimmed = line.trim()
    if (!trimmed) continue
    const idx = trimmed.indexOf('=')
    if (idx > 0) metadata[trimmed.slice(0, idx).trim()] = trimmed.slice(idx + 1).trim()
  }
  savingMeta.value = true
  try {
    await registryApi.governInstance({
      namespaceId: activeNs.value,
      groupName: metaTarget.value.groupName,
      serviceName: activeService.value,
      instanceId: metaTarget.value.instanceId,
      weight: metaWeight.value,
      metadata,
    })
    metaVisible.value = false
    ElMessage.success('权重与标签已保存')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingMeta.value = false
  }
}

function openConfig(cfg: ConfigItem) {
  emit('update:modelValue', false)
  emit('open-config', { namespaceId: cfg.namespaceId, groupName: cfg.groupName, dataId: cfg.dataId })
}

function quickCreateConfig() {
  emit('update:modelValue', false)
  emit('open-config', {
    namespaceId: activeNs.value,
    groupName: props.groupName || 'DEFAULT_GROUP',
    dataId: `${activeService.value}-${activeNs.value}.yml`,
    isNew: true,
  })
}

function policyTypeLabel(t: string) {
  return t === 'ROUTE' ? '泳道路由' : t === 'RATE_LIMIT' ? 'QPS 限流' : t === 'CIRCUIT_BREAKER' ? '熔断' : t
}

function summarizePolicy(pol: TrafficPolicyItem) {
  try {
    const s = JSON.parse(pol.specJson || '{}')
    if (pol.policyType === 'ROUTE') {
      const parts: string[] = []
      if (s.targetLane) parts.push(`泳道 ${s.targetLane}`)
      if (s.headerName && s.headerValue) parts.push(`头 ${s.headerName}=${s.headerValue}`)
      if (s.percentage || s.weight) parts.push(`比例 ${s.percentage || s.weight}%`)
      return parts.join(' · ') || pol.specJson
    }
    if (pol.policyType === 'RATE_LIMIT') return `上限 ${s.qps ?? '-'} QPS`
    if (pol.policyType === 'CIRCUIT_BREAKER') return `错误率 ${s.errorPct ?? '-'}% · 窗口 ${s.windowSec ?? '-'}s`
  } catch {}
  return pol.specJson
}

function openPolicyForm(pol: TrafficPolicyItem | null) {
  advJsonOpen.value = []
  policyForm.isEdit = Boolean(pol)
  policyForm.policyCode = pol?.policyCode || `${activeService.value}-lane`
  policyForm.policyName = pol?.policyName || '灰度泳道路由'
  policyForm.policyType = pol?.policyType || 'ROUTE'
  policyForm.priority = pol?.priority ?? 10
  policyForm.targetLane = 'canary'
  policyForm.percentage = 0
  policyForm.headerName = ''
  policyForm.headerValue = ''
  policyForm.qps = 200
  policyForm.errorPct = 50
  policyForm.windowSec = 30
  policyForm.customJson = ''
  if (pol?.specJson) {
    try {
      const s = JSON.parse(pol.specJson)
      if (s.targetLane) policyForm.targetLane = s.targetLane
      if (s.percentage !== undefined) policyForm.percentage = Number(s.percentage)
      if (s.headerName) policyForm.headerName = s.headerName
      if (s.headerValue) policyForm.headerValue = s.headerValue
      if (s.qps !== undefined) policyForm.qps = Number(s.qps)
      if (s.errorPct !== undefined) policyForm.errorPct = Number(s.errorPct)
      if (s.windowSec !== undefined) policyForm.windowSec = Number(s.windowSec)
    } catch {
      policyForm.customJson = pol.specJson
      advJsonOpen.value = ['json']
    }
  }
  policyVisible.value = true
}

async function savePolicy() {
  if (!policyForm.policyCode.trim() || !policyForm.policyName.trim()) {
    ElMessage.warning('请填写策略编码与名称')
    return
  }
  let specJson = policyForm.customJson.trim()
  if (!specJson) {
    if (policyForm.policyType === 'ROUTE') {
      const obj: Record<string, any> = { targetLane: policyForm.targetLane.trim() || 'canary' }
      if (policyForm.headerName.trim() && policyForm.headerValue.trim()) {
        obj.headerName = policyForm.headerName.trim()
        obj.headerValue = policyForm.headerValue.trim()
      }
      if (policyForm.percentage > 0) obj.percentage = policyForm.percentage
      specJson = JSON.stringify(obj)
    } else if (policyForm.policyType === 'RATE_LIMIT') {
      specJson = JSON.stringify({ qps: policyForm.qps })
    } else {
      specJson = JSON.stringify({ errorPct: policyForm.errorPct, windowSec: policyForm.windowSec })
    }
  }
  savingPolicy.value = true
  try {
    await registryApi.saveTrafficPolicy({
      namespaceId: activeNs.value,
      policyCode: policyForm.policyCode.trim(),
      policyName: policyForm.policyName.trim(),
      serviceName: activeService.value,
      policyType: policyForm.policyType,
      priority: policyForm.priority,
      specJson,
      enabled: true,
    })
    policyVisible.value = false
    ElMessage.success('流量策略已保存')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存策略失败')
  } finally {
    savingPolicy.value = false
  }
}

async function togglePolicy(pol: TrafficPolicyItem, enabled: boolean) {
  try {
    await registryApi.saveTrafficPolicy({ ...pol, enabled })
    ElMessage.success(enabled ? '策略已启用' : '策略已停用')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '切换失败')
  }
}

async function removePolicy(pol: TrafficPolicyItem) {
  try {
    await registryApi.deleteTrafficPolicy(activeNs.value, pol.policyCode)
    ElMessage.success('策略已删除')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

async function toggleFlag(fl: FeatureFlagItem, enabled: boolean) {
  try {
    await registryApi.saveFlag({ ...fl, enabled })
    ElMessage.success(enabled ? '特性开关已开启' : '特性开关已关闭')
    await loadContext()
  } catch (e: any) {
    ElMessage.error(e?.message || '更新开关失败')
  }
}

function formatAgo(ms: number) {
  if (!ms) return '-'
  const sec = Math.max(0, Math.round((Date.now() - ms) / 1000))
  if (sec < 60) return `${sec}s 前`
  return `${Math.floor(sec / 60)}m 前`
}

async function copyText(text: string, msg: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(msg)
  } catch {}
}
</script>

<style scoped lang="scss">
.drawer-head {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
  padding-right: 12px;
}
.head-top {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.back-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 10px;
  border: 1px solid var(--reg-line-ctl);
  border-radius: 999px;
  background: var(--reg-surface);
  color: var(--reg-brand-deep);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.head-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  h2 {
    margin: 0;
    font-size: 19px;
    color: var(--reg-ink);
  }
}
.head-actions {
  margin-left: auto;
  display: flex;
  gap: 8px;
}
.drawer-body {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.ctx-seg {
  width: 100%;
}
.ctx-pane {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.pane-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.pane-hint {
  font-size: 12.5px;
  color: var(--reg-ink-mute);
}
.batch-inline {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.inst-list, .card-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.inst-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  background: var(--reg-surface);
  &.muted { opacity: 0.72; background: var(--reg-sunken); }
}
.ir-main {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.ir-addr {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.addr-txt {
  font-weight: 700;
  color: var(--reg-ink);
}
.ir-meta {
  display: flex;
  gap: 12px;
  font-size: 12px;
  color: var(--reg-ink-mute);
  flex-wrap: wrap;
}
.ir-ops {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.mini-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  background: var(--reg-surface);
}
.mc-info {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  flex: 1;
}
.mc-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.mc-title {
  font-weight: 600;
  color: var(--reg-ink);
  font-size: 13.5px;
}
.mc-pri {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.mc-sub {
  font-size: 12px;
  color: var(--reg-ink-mute);
}
.mc-ops {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.sub-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--reg-line);
  &:last-child { border-bottom: none; }
}
.sub-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.sub-title {
  font-size: 13px;
  font-weight: 700;
  color: var(--reg-ink);
}
.empty-line {
  font-size: 12.5px;
  color: var(--reg-ink-mute);
}
.pill-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.nav-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
  padding: 0 12px;
  border-radius: 999px;
  border: 1px solid var(--reg-line);
  background: var(--reg-sunken);
  color: var(--reg-ink-body);
  font-size: 12.5px;
  &.clickable {
    cursor: pointer;
    &:hover { border-color: var(--reg-brand-accent); color: var(--reg-brand-deep); background: var(--reg-brand-wash); }
  }
}
.np-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  &.ok { background: #16a34a; }
  &.bad { background: #dc2626; }
}
.flag-bar-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}
.flag-track {
  width: 120px;
  height: 6px;
  border-radius: 999px;
  background: var(--reg-sunken);
  overflow: hidden;
}
.flag-fill {
  height: 100%;
  background: var(--reg-brand-accent);
  border-radius: 999px;
}
.form-2col {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
}
.adv-collapse {
  margin-top: 6px;
}
</style>
