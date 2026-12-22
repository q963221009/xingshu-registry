<template>
  <div class="reg-card">
    <!-- 顶部 4 板块切换条 -->
    <div class="stat-strip">
      <button class="stat-chip" :class="{ active: subTab === 'flags' }" @click="subTab = 'flags'">
        <span class="chip-dot violet" />OpenFeature 特性开关<span class="chip-count">{{ flags.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: subTab === 'traffic' }" @click="subTab = 'traffic'">
        <span class="chip-dot blue" />流量治理策略<span class="chip-count">{{ policies.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: subTab === 'xds' }" @click="switchToXds">
        <span class="chip-dot cyan" />Envoy xDS v3 快照
      </button>
      <button class="stat-chip" :class="{ active: subTab === 'spiffe' }" @click="switchToSpiffe">
        <span class="chip-dot green" />PQC-SPIFFE 零信任 CA
      </button>
    </div>

    <!-- 板块 1: CNCF OpenFeature 特性开关 -->
    <template v-if="subTab === 'flags'">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-select :model-value="globalNs" style="width: 150px" @change="(v: string) => emit('update:globalNs', v)">
            <el-option label="全部命名空间" value="" />
            <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
          </el-select>
          <el-input v-model="flagKw" placeholder="搜索开关 Key / 名称 / 绑定服务..." clearable style="width: 240px" />
        </div>
        <div class="toolbar-actions">
          <el-button @click="loadFlags">刷新</el-button>
          <el-button v-if="canWrite" type="primary" @click="openFlagEditor(null)">新建特性开关</el-button>
        </div>
      </div>

      <el-table v-loading="loadingFlags" :data="filteredFlags" row-key="flagKey" stripe>
        <el-table-column label="特性开关 Key / 名称" min-width="230">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="cell-title mono">{{ row.flagKey }}</span>
              <span class="cell-sub">{{ row.flagName }} · {{ row.namespaceId }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="类型 / 默认变体" width="150">
          <template #default="{ row }">
            <span class="reg-pill info mono">{{ row.valueType }}</span>
            <span class="mono" style="margin-left: 6px; font-size: 12px">{{ row.defaultVariant }}</span>
          </template>
        </el-table-column>
        <el-table-column label="渐进式放量 (SHA-256 分桶)" width="200">
          <template #default="{ row }">
            <div class="rollout-cell">
              <div class="rollout-track">
                <div class="rollout-fill" :style="{ width: `${row.rolloutPercent || 0}%` }" />
              </div>
              <span class="mono" style="font-weight: 700; font-size: 12px">{{ row.rolloutPercent || 0 }}%</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="绑定微服务" width="150">
          <template #default="{ row }">
            <span class="mono" style="font-size: 12px">{{ row.linkedService || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" :disabled="!canWrite" @change="(v: boolean) => quickToggleFlag(row, v)" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="175" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" @click="openEvalSandbox(row)">求值沙箱</el-button>
              <el-button v-if="canWrite" link type="primary" @click="openFlagEditor(row)">编辑</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认删除特性开关 ${row.flagKey}？`" @confirm="doDeleteFlag(row)">
                <template #reference>
                  <el-button link type="danger">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="尚未创建 OpenFeature 特性开关，可点击「新建特性开关」实现按租户与百分比渐进放量" :image-size="60" />
        </template>
      </el-table>
    </template>

    <!-- 板块 2: 实时流量治理策略 -->
    <template v-else-if="subTab === 'traffic'">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-select :model-value="globalNs" style="width: 150px" @change="(v: string) => emit('update:globalNs', v)">
            <el-option label="全部命名空间" value="" />
            <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
          </el-select>
          <el-select v-model="policyTypeFilter" style="width: 160px" placeholder="全部策略类型" clearable>
            <el-option label="全部策略类型" value="" />
            <el-option label="ROUTE · 泳道/权重路由" value="ROUTE" />
            <el-option label="RATE_LIMIT · 限流护栏" value="RATE_LIMIT" />
            <el-option label="CIRCUIT_BREAKER · 熔断" value="CIRCUIT_BREAKER" />
            <el-option label="FAULT_INJECTION · 混沌注入" value="FAULT_INJECTION" />
          </el-select>
        </div>
        <div class="toolbar-actions">
          <el-button @click="loadPolicies">刷新</el-button>
          <el-button v-if="canWrite" type="primary" @click="openPolicyEditor(null)">新建流量策略</el-button>
        </div>
      </div>

      <el-table v-loading="loadingPolicies" :data="filteredPolicies" row-key="policyCode" stripe>
        <el-table-column label="策略编码 / 名称" min-width="210">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="cell-title">{{ row.policyName }}</span>
              <span class="cell-sub mono">{{ row.policyCode }} · {{ row.namespaceId }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="serviceName" label="目标微服务" width="165">
          <template #default="{ row }">
            <span class="reg-pill info mono">{{ row.serviceName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="策略类型" width="150">
          <template #default="{ row }">
            <span class="reg-pill mono" :class="row.policyType === 'FAULT_INJECTION' ? 'err' : row.policyType === 'CIRCUIT_BREAKER' ? 'amber' : 'violet'">
              {{ row.policyType }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="策略规则 (JSON)" min-width="240">
          <template #default="{ row }">
            <code class="spec-inline mono">{{ row.specJson }}</code>
          </template>
        </el-table-column>
        <el-table-column prop="priority" label="优先级" width="80" align="right" />
        <el-table-column label="操作" width="130" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button v-if="canWrite" link type="primary" @click="openPolicyEditor(row)">编辑</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认删除策略 ${row.policyCode}？`" @confirm="doDeletePolicy(row)">
                <template #reference>
                  <el-button link type="danger">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="尚未配置流量治理策略，创建的策略会自动编译进 Envoy xDS v3 快照" :image-size="60" />
        </template>
      </el-table>
    </template>

    <!-- 板块 3: Envoy xDS v3 实时编译器 -->
    <template v-else-if="subTab === 'xds'">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-select :model-value="globalNs || 'prod'" style="width: 160px" @change="(v: string) => { emit('update:globalNs', v); loadXds(v) }">
            <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
          </el-select>
          <span v-if="xdsData" class="reg-pill ok mono">CDS Clusters: {{ xdsData.clusterCount }}</span>
          <span v-if="xdsData" class="reg-pill violet mono">Active Policies: {{ xdsData.policyCount }}</span>
          <span v-if="xdsData" class="reg-pill info mono">{{ xdsData.versionInfo }}</span>
        </div>
        <div class="toolbar-actions">
          <el-button @click="copyXds">复制 xDS JSON</el-button>
          <el-button type="primary" :loading="loadingXds" @click="loadXds(globalNs || 'prod')">实时重编译 xDS v3</el-button>
        </div>
      </div>
      <pre class="code-stage mono">{{ xdsJson }}</pre>
    </template>

    <!-- 板块 4: PQC-SPIFFE 后量子零信任 CA -->
    <template v-else>
      <div class="spiffe-grid">
        <div class="spiffe-panel">
          <div class="panel-head">
            <h3>NIST FIPS 204 ML-DSA-65 工作负载身份颁发机构</h3>
            <span class="reg-pill ok mono">{{ spiffeStatus?.trustDomain || 'xingshu.local' }}</span>
          </div>
          <div class="ca-kpis">
            <div class="ca-kpi">
              <span class="k-lbl">签名算法</span>
              <span class="k-val mono">{{ spiffeStatus?.algorithm || 'ML-DSA-65' }}</span>
            </div>
            <div class="ca-kpi">
              <span class="k-lbl">CA Key ID</span>
              <span class="k-val mono">{{ spiffeStatus?.dsaKeyId || '-' }}</span>
            </div>
            <div class="ca-kpi">
              <span class="k-lbl">累计签发 / 验签</span>
              <span class="k-val mono">{{ spiffeStatus?.issuedCount ?? 0 }} / {{ spiffeStatus?.verifiedCount ?? 0 }}</span>
            </div>
          </div>

          <el-form :model="svidForm" label-position="top" style="margin-top: 14px">
            <div class="form-grid-3">
              <el-form-item label="命名空间">
                <el-input v-model="svidForm.namespaceId" />
              </el-form-item>
              <el-form-item label="工作负载类别">
                <el-select v-model="svidForm.workloadKind" style="width: 100%">
                  <el-option label="service (微服务)" value="service" />
                  <el-option label="agent (AI 智能体)" value="agent" />
                  <el-option label="mcp (MCP Server)" value="mcp" />
                  <el-option label="gateway (边缘网关)" value="gateway" />
                </el-select>
              </el-form-item>
              <el-form-item label="TTL (秒)">
                <el-input-number v-model="svidForm.ttlSec" :min="60" :max="86400" style="width: 100%" />
              </el-form-item>
            </div>
            <el-form-item label="工作负载名称 (workloadName)">
              <el-input v-model="svidForm.workloadName" placeholder="例如 order-service 或 sre-commander" />
            </el-form-item>
            <el-button v-if="canWrite" type="primary" :loading="issuingSvid" @click="doIssueSvid">签发短期 ML-DSA-65 SVID</el-button>
          </el-form>

          <div v-if="issuedSvid" class="svid-result">
            <div class="svid-meta">
              <span class="reg-pill violet mono">{{ issuedSvid.spiffeId }}</span>
              <el-button size="small" link type="danger" v-if="canWrite" @click="doRevokeSvid(issuedSvid.svidId)">紧急吊销此凭证</el-button>
            </div>
            <el-input :model-value="issuedSvid.token" type="textarea" :rows="3" readonly class="mono" style="margin-top: 8px" />
          </div>
        </div>

        <div class="spiffe-panel">
          <div class="panel-head">
            <h3>零信任工作负载 SVID 验签工作台</h3>
            <span class="reg-pill info mono">XSPQC1.*</span>
          </div>
          <el-input
            v-model="verifyInput"
            type="textarea"
            :rows="5"
            class="mono"
            placeholder="粘贴 XSPQC1.<payload>.<ml_dsa_65_sig> 凭证进行即时验签与吊销状态核查..."
          />
          <div style="margin-top: 10px; display: flex; gap: 8px">
            <el-button type="primary" :loading="verifyingSvid" @click="doVerifySvid">立即执行 ML-DSA-65 验签</el-button>
            <el-button v-if="issuedSvid" @click="verifyInput = issuedSvid.token">填入刚签发凭证</el-button>
          </div>
          <pre v-if="verifyResult" class="code-stage mono" style="margin-top: 12px; max-height: 220px">{{ JSON.stringify(verifyResult, null, 2) }}</pre>
        </div>
      </div>
    </template>

    <!-- 居中模态框：编辑特性开关 -->
    <el-dialog
      v-model="flagDialogVisible"
      :title="flagForm.isEdit ? `编辑特性开关 · ${flagForm.flagKey}` : '新建 OpenFeature 特性开关'"
      width="640px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="flagForm" label-position="top">
        <div class="form-grid-2">
          <el-form-item label="命名空间">
            <el-select v-model="flagForm.namespaceId" style="width: 100%" :disabled="flagForm.isEdit">
              <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
            </el-select>
          </el-form-item>
          <el-form-item label="值类型">
            <el-select v-model="flagForm.valueType" style="width: 100%">
              <el-option label="BOOLEAN" value="BOOLEAN" />
              <el-option label="STRING" value="STRING" />
              <el-option label="NUMBER" value="NUMBER" />
              <el-option label="JSON" value="JSON" />
            </el-select>
          </el-form-item>
          <el-form-item label="开关 Key (flagKey)">
            <el-input v-model="flagForm.flagKey" :disabled="flagForm.isEdit" placeholder="例如 ai_auto_reconcile" />
          </el-form-item>
          <el-form-item label="展示名称">
            <el-input v-model="flagForm.flagName" placeholder="例如 AI 自动对账引擎" />
          </el-form-item>
          <el-form-item label="默认变体 (defaultVariant)">
            <el-input v-model="flagForm.defaultVariant" placeholder="off" />
          </el-form-item>
          <el-form-item label="关联微服务 (用于拓扑联动)">
            <el-input v-model="flagForm.linkedService" placeholder="order-service" />
          </el-form-item>
        </div>
        <el-form-item :label="`确定性 SHA-256 百分比放量：${flagForm.rolloutPercent}%`">
          <el-slider v-model="flagForm.rolloutPercent" :min="0" :max="100" show-input />
        </el-form-item>
        <el-form-item label="多变体定义 (variantsJson)">
          <el-input v-model="flagForm.variantsJson" class="mono" />
        </el-form-item>
        <el-form-item label="有序条件规则 (rulesJson，支持 EQUALS / IN / CONTAINS / PREFIX)">
          <el-input v-model="flagForm.rulesJson" type="textarea" :rows="3" class="mono" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="flagDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFlag" @click="submitFlag">保存并生效</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：OpenFeature 求值沙箱 -->
    <el-dialog
      v-model="evalVisible"
      :title="`特性开关实时求值沙箱 · ${evalTarget?.flagKey}`"
      width="560px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="分桶主键 (targetingKey，如用户 ID / 租户编码)">
          <el-input v-model="evalTargetingKey" placeholder="user-10086" />
        </el-form-item>
        <el-form-item label="上下文属性 JSON (context)">
          <el-input v-model="evalContextJson" type="textarea" :rows="3" class="mono" />
        </el-form-item>
      </el-form>
      <div v-if="evalResult" class="eval-res-box">
        <div class="eval-row"><span>命中变体 (variant)</span><strong class="mono">{{ evalResult.variant }}</strong></div>
        <div class="eval-row"><span>求值结果 (value)</span><strong class="mono">{{ JSON.stringify(evalResult.value) }}</strong></div>
        <div class="eval-row"><span>决策原因 (reason)</span><span class="reg-pill ok mono">{{ evalResult.reason }}</span></div>
        <div v-if="evalResult.matchedRule" class="eval-row"><span>命中规则</span><code class="mono">{{ evalResult.matchedRule }}</code></div>
      </div>
      <template #footer>
        <el-button @click="evalVisible = false">关闭</el-button>
        <el-button type="primary" :loading="evalLoading" @click="runEval">执行实时求值</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：编辑流量策略 -->
    <el-dialog
      v-model="policyDialogVisible"
      :title="policyForm.isEdit ? `编辑流量策略 · ${policyForm.policyCode}` : '新建实时流量治理策略'"
      width="640px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="policyForm" label-position="top">
        <div class="form-grid-2">
          <el-form-item label="命名空间">
            <el-select v-model="policyForm.namespaceId" style="width: 100%" :disabled="policyForm.isEdit">
              <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
            </el-select>
          </el-form-item>
          <el-form-item label="策略类型">
            <el-select v-model="policyForm.policyType" style="width: 100%" @change="applyPolicyPreset">
              <el-option label="ROUTE · 泳道染色/权重分流" value="ROUTE" />
              <el-option label="RATE_LIMIT · 集群限流" value="RATE_LIMIT" />
              <el-option label="CIRCUIT_BREAKER · 熔断器" value="CIRCUIT_BREAKER" />
              <el-option label="FAULT_INJECTION · 混沌故障注入" value="FAULT_INJECTION" />
            </el-select>
          </el-form-item>
          <el-form-item label="策略编码">
            <el-input v-model="policyForm.policyCode" :disabled="policyForm.isEdit" placeholder="order-canary-lane" />
          </el-form-item>
          <el-form-item label="策略名称">
            <el-input v-model="policyForm.policyName" placeholder="订单泳道灰度路由" />
          </el-form-item>
          <el-form-item label="目标微服务">
            <el-input v-model="policyForm.serviceName" placeholder="order-service" />
          </el-form-item>
          <el-form-item label="优先级 (越小越先匹配)">
            <el-input-number v-model="policyForm.priority" :min="1" :max="999" style="width: 100%" />
          </el-form-item>
        </div>
        <el-form-item label="策略规格 JSON (specJson)">
          <el-input v-model="policyForm.specJson" type="textarea" :rows="4" class="mono" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingPolicy" @click="submitPolicy">发布流量策略</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type FeatureFlagItem,
  type FlagEvalResult,
  type NamespaceItem,
  type PqcSpiffeStatus,
  type TrafficPolicyItem,
  type WorkloadSvidItem,
} from '../api/registry'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  canWrite: boolean
}>()
const emit = defineEmits<{ (e: 'update:globalNs', v: string): void }>()

const subTab = ref<'flags' | 'traffic' | 'xds' | 'spiffe'>('flags')

// Flags
const loadingFlags = ref(false)
const savingFlag = ref(false)
const flags = ref<FeatureFlagItem[]>([])
const flagKw = ref('')
const flagDialogVisible = ref(false)
const flagForm = reactive({
  isEdit: false,
  namespaceId: 'prod',
  flagKey: '',
  flagName: '',
  valueType: 'BOOLEAN' as FeatureFlagItem['valueType'],
  defaultVariant: 'off',
  variantsJson: '{"on":true,"off":false}',
  rulesJson: '[{"attribute":"tenant","operator":"IN","value":"vip01,beta","variant":"on"}]',
  rolloutPercent: 0,
  linkedService: '',
  enabled: true,
  description: '',
})

const evalVisible = ref(false)
const evalLoading = ref(false)
const evalTarget = ref<FeatureFlagItem | null>(null)
const evalTargetingKey = ref('user-10086')
const evalContextJson = ref('{"tenant":"vip01"}')
const evalResult = ref<FlagEvalResult | null>(null)

// Traffic & xDS
const loadingPolicies = ref(false)
const savingPolicy = ref(false)
const policies = ref<TrafficPolicyItem[]>([])
const policyTypeFilter = ref('')
const policyDialogVisible = ref(false)
const policyForm = reactive({
  isEdit: false,
  namespaceId: 'prod',
  policyCode: '',
  policyName: '',
  serviceName: '',
  policyType: 'ROUTE' as TrafficPolicyItem['policyType'],
  priority: 100,
  specJson: '{"header":"x-xingshu-lane","value":"canary","weight":100}',
  enabled: true,
  description: '',
})

const loadingXds = ref(false)
const xdsData = ref<Record<string, any> | null>(null)
const xdsJson = computed(() => (xdsData.value ? JSON.stringify(xdsData.value, null, 2) : '// 正在编译 Envoy xDS v3 快照...'))

// PQC-SPIFFE CA
const spiffeStatus = ref<PqcSpiffeStatus | null>(null)
const issuingSvid = ref(false)
const verifyingSvid = ref(false)
const svidForm = reactive({ namespaceId: 'prod', workloadKind: 'service', workloadName: 'order-service', ttlSec: 3600 })
const issuedSvid = ref<WorkloadSvidItem | null>(null)
const verifyInput = ref('')
const verifyResult = ref<Record<string, any> | null>(null)

const filteredFlags = computed(() => {
  const kw = flagKw.value.trim().toLowerCase()
  if (!kw) return flags.value
  return flags.value.filter((f) => `${f.flagKey} ${f.flagName} ${f.linkedService}`.toLowerCase().includes(kw))
})

const filteredPolicies = computed(() => {
  if (!policyTypeFilter.value) return policies.value
  return policies.value.filter((p) => p.policyType === policyTypeFilter.value)
})

async function loadFlags() {
  loadingFlags.value = true
  try {
    flags.value = await registryApi.listFlags(props.globalNs)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载特性开关失败')
  } finally {
    loadingFlags.value = false
  }
}

async function loadPolicies() {
  loadingPolicies.value = true
  try {
    policies.value = await registryApi.listTrafficPolicies(props.globalNs)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载流量策略失败')
  } finally {
    loadingPolicies.value = false
  }
}

async function loadXds(ns = 'prod') {
  loadingXds.value = true
  try {
    xdsData.value = await registryApi.getEnvoyXdsSnapshot(ns || 'prod')
  } catch (e: any) {
    ElMessage.error(e?.message || '编译 Envoy xDS 快照失败')
  } finally {
    loadingXds.value = false
  }
}

async function switchToXds() {
  subTab.value = 'xds'
  await loadXds(props.globalNs || 'prod')
}

async function switchToSpiffe() {
  subTab.value = 'spiffe'
  try {
    spiffeStatus.value = await registryApi.getSpiffeStatus()
  } catch {}
}

function openFlagEditor(row: FeatureFlagItem | null) {
  if (!row) {
    Object.assign(flagForm, {
      isEdit: false,
      namespaceId: props.globalNs || 'prod',
      flagKey: '',
      flagName: '',
      valueType: 'BOOLEAN',
      defaultVariant: 'off',
      variantsJson: '{"on":true,"off":false}',
      rulesJson: '[{"attribute":"tenant","operator":"IN","value":"vip01,beta","variant":"on"}]',
      rolloutPercent: 10,
      linkedService: '',
      enabled: true,
      description: '',
    })
  } else {
    Object.assign(flagForm, { isEdit: true, ...row })
  }
  flagDialogVisible.value = true
}

async function submitFlag() {
  if (!flagForm.flagKey.trim()) {
    ElMessage.warning('请填写 flagKey')
    return
  }
  savingFlag.value = true
  try {
    await registryApi.saveFlag({ ...flagForm })
    ElMessage.success('特性开关已发布生效')
    flagDialogVisible.value = false
    loadFlags()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存开关失败')
  } finally {
    savingFlag.value = false
  }
}

async function quickToggleFlag(row: FeatureFlagItem, val: boolean) {
  try {
    await registryApi.saveFlag({ ...row, enabled: val })
    row.enabled = val
    ElMessage.success(val ? `已开启 ${row.flagKey}` : `已关闭 ${row.flagKey}`)
  } catch (e: any) {
    ElMessage.error(e?.message || '切换失败')
  }
}

async function doDeleteFlag(row: FeatureFlagItem) {
  await registryApi.deleteFlag(row.namespaceId, row.flagKey)
  ElMessage.success('已删除特性开关')
  loadFlags()
}

function openEvalSandbox(row: FeatureFlagItem) {
  evalTarget.value = row
  evalResult.value = null
  evalVisible.value = true
}

async function runEval() {
  if (!evalTarget.value) return
  let ctx: Record<string, any> = {}
  try {
    ctx = JSON.parse(evalContextJson.value || '{}')
  } catch {
    ElMessage.warning('context JSON 格式非法')
    return
  }
  evalLoading.value = true
  try {
    evalResult.value = await registryApi.evaluateFlag({
      namespaceId: evalTarget.value.namespaceId,
      flagKey: evalTarget.value.flagKey,
      targetingKey: evalTargetingKey.value,
      context: ctx,
    })
  } catch (e: any) {
    ElMessage.error(e?.message || '求值失败')
  } finally {
    evalLoading.value = false
  }
}

function openPolicyEditor(row: TrafficPolicyItem | null) {
  if (!row) {
    Object.assign(policyForm, {
      isEdit: false,
      namespaceId: props.globalNs || 'prod',
      policyCode: '',
      policyName: '',
      serviceName: '',
      policyType: 'ROUTE',
      priority: 100,
      specJson: '{"header":"x-xingshu-lane","value":"canary","weight":100}',
      enabled: true,
      description: '',
    })
  } else {
    Object.assign(policyForm, { isEdit: true, ...row })
  }
  policyDialogVisible.value = true
}

function applyPolicyPreset(type: string) {
  if (policyForm.isEdit) return
  if (type === 'ROUTE') policyForm.specJson = '{"header":"x-xingshu-lane","value":"canary","weight":100}'
  else if (type === 'RATE_LIMIT') policyForm.specJson = '{"qps":2000,"burst":400,"strategy":"TOKEN_BUCKET"}'
  else if (type === 'CIRCUIT_BREAKER') policyForm.specJson = '{"thresholds":[{"max_connections":1024,"max_pending_requests":512}]}'
  else if (type === 'FAULT_INJECTION') policyForm.specJson = '{"delay_ms":300,"percentage":5}'
}

async function submitPolicy() {
  if (!policyForm.policyCode.trim() || !policyForm.serviceName.trim()) {
    ElMessage.warning('请填写策略编码和目标微服务')
    return
  }
  savingPolicy.value = true
  try {
    await registryApi.saveTrafficPolicy({ ...policyForm })
    ElMessage.success('流量策略已生效并同步至 Envoy xDS 快照')
    policyDialogVisible.value = false
    loadPolicies()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存策略失败')
  } finally {
    savingPolicy.value = false
  }
}

async function doDeletePolicy(row: TrafficPolicyItem) {
  await registryApi.deleteTrafficPolicy(row.namespaceId, row.policyCode)
  ElMessage.success('已删除流量策略')
  loadPolicies()
}

async function copyXds() {
  try {
    await navigator.clipboard.writeText(xdsJson.value)
    ElMessage.success('已复制 Envoy xDS v3 JSON 快照')
  } catch {}
}

async function doIssueSvid() {
  issuingSvid.value = true
  try {
    issuedSvid.value = await registryApi.issueWorkloadSvid({ ...svidForm })
    verifyInput.value = issuedSvid.value.token
    spiffeStatus.value = await registryApi.getSpiffeStatus()
    ElMessage.success(`已签发 ${issuedSvid.value.spiffeId}`)
  } catch (e: any) {
    ElMessage.error(e?.message || '签发 SVID 失败')
  } finally {
    issuingSvid.value = false
  }
}

async function doVerifySvid() {
  if (!verifyInput.value.trim()) {
    ElMessage.warning('请输入 SVID Token')
    return
  }
  verifyingSvid.value = true
  try {
    verifyResult.value = await registryApi.verifyWorkloadSvid(verifyInput.value.trim())
    spiffeStatus.value = await registryApi.getSpiffeStatus()
  } catch (e: any) {
    ElMessage.error(e?.message || '验签失败')
  } finally {
    verifyingSvid.value = false
  }
}

async function doRevokeSvid(svidId: string) {
  await registryApi.revokeWorkloadSvid(svidId)
  ElMessage.warning(`已全集群吊销 ${svidId}，再次验签将立即拒绝`)
  if (verifyInput.value) await doVerifySvid()
}

watch(() => props.globalNs, () => {
  loadFlags()
  loadPolicies()
  if (subTab.value === 'xds') loadXds(props.globalNs || 'prod')
})

onMounted(() => {
  loadFlags()
  loadPolicies()
})
</script>

<style scoped lang="scss">
.form-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.form-grid-3 {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0 12px;
}
.rollout-cell {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rollout-track {
  flex: 1;
  height: 7px;
  border-radius: 999px;
  background: var(--reg-sunken);
  overflow: hidden;
}
.rollout-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, var(--reg-brand-deep), #0f766e);
}
.spec-inline {
  font-size: 11.5px;
  padding: 2px 6px;
  border-radius: 6px;
  background: var(--reg-sunken);
  color: var(--reg-ink-body);
}
.code-stage {
  margin: 0;
  padding: 14px 16px;
  max-height: 480px;
  overflow: auto;
  border-radius: 12px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.55;
}
.spiffe-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.spiffe-panel {
  border: 1px solid var(--reg-line);
  border-radius: 14px;
  padding: 16px 18px;
  background: var(--reg-surface);
}
.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  h3 {
    margin: 0;
    font-size: 15px;
    font-weight: 700;
  }
}
.ca-kpis {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}
.ca-kpi {
  background: var(--reg-sunken);
  border-radius: 10px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  .k-lbl {
    font-size: 11px;
    color: var(--reg-ink-mute);
  }
  .k-val {
    font-size: 12.5px;
    font-weight: 700;
    color: var(--reg-ink);
  }
}
.svid-result {
  margin-top: 14px;
  padding: 12px;
  border-radius: 10px;
  background: var(--reg-sunken);
}
.svid-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.eval-res-box {
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  padding: 12px 14px;
  background: var(--reg-sunken);
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.eval-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
}
</style>
