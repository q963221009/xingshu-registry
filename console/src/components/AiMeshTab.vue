<template>
  <div class="reg-card">
    <!-- 顶部类型与健康态势过滤条 -->
    <div class="stat-strip">
      <button class="stat-chip" :class="{ active: typeFilter === '' }" @click="typeFilter = ''">
        <span class="chip-dot blue" />全部 AI 资产<span class="chip-count">{{ assets.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: typeFilter === 'MCP_HTTP' }" @click="typeFilter = 'MCP_HTTP'">
        <span class="chip-dot violet" />MCP Server<span class="chip-count">{{ countByType('MCP_HTTP') + countByType('MCP_SSE') }}</span>
      </button>
      <button class="stat-chip" :class="{ active: typeFilter === 'A2A_AGENT' }" @click="typeFilter = 'A2A_AGENT'">
        <span class="chip-dot cyan" />A2A Agent<span class="chip-count">{{ countByType('A2A_AGENT') }}</span>
      </button>
      <button class="stat-chip" :class="{ active: typeFilter === 'MODEL_ENDPOINT' }" @click="typeFilter = 'MODEL_ENDPOINT'">
        <span class="chip-dot amber" />模型端点池<span class="chip-count">{{ countByType('MODEL_ENDPOINT') }}</span>
      </button>
      <span class="stat-chip static-chip" style="margin-left: auto">
        <span class="chip-dot green" />健康在线<span class="chip-count">{{ healthyCount }}/{{ assets.length }}</span>
      </span>
    </div>

    <!-- 工具栏 -->
    <div class="list-toolbar">
      <div class="toolbar-filters">
        <el-select :model-value="globalNs" style="width: 150px" @change="(v: string) => emit('update:globalNs', v)">
          <el-option label="全部命名空间" value="" />
          <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索编码、名称、能力标签或 MCP 工具..."
          clearable
          style="width: 270px"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <div class="toolbar-actions">
        <el-button @click="openMcpSandbox">星枢内置 MCP 沙箱</el-button>
        <el-button v-if="canWrite" :loading="seeding" @click="doSeedDemo">导入示例资产</el-button>
        <el-button v-if="canWrite" type="primary" @click="openEditor(null)">注册 AI / MCP 资产</el-button>
      </div>
    </div>

    <!-- 资产表格 -->
    <el-table v-loading="loading" :data="filteredAssets" row-key="assetCode" stripe>
      <el-table-column label="AI 资产 / 协议" min-width="240">
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-title">{{ row.assetName }}</span>
              <span class="reg-pill mono" :class="typeTone(row.assetType)" style="height: 22px; font-size: 11px">
                {{ row.assetType }}
              </span>
            </div>
            <span class="cell-sub mono">{{ row.assetCode }} · {{ row.protocol }} · {{ row.namespaceId }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="接入端点 / 灰度路由" min-width="230">
        <template #default="{ row }">
          <div class="cell-main">
            <span class="mono" style="font-size: 12.5px; color: var(--reg-ink-body)">{{ row.endpointUrl || '-' }}</span>
            <div class="cell-sub mono" style="display: flex; gap: 6px; align-items: center">
              <span>{{ row.version }}</span>
              <span v-if="row.grayVersion" class="reg-pill amber" style="height: 20px; font-size: 11px">
                灰度 {{ row.grayVersion }} ({{ row.grayRules || '*' }})
              </span>
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="能力标签与工具数" min-width="200">
        <template #default="{ row }">
          <div class="cap-wrap">
            <span v-for="cap in parseCapList(row.capabilitiesJson).slice(0, 3)" :key="cap" class="cap-tag mono">
              {{ cap }}
            </span>
            <span v-if="row.toolCount" class="reg-pill violet mono" style="height: 22px; font-size: 11px">
              {{ row.toolCount }} Tools
            </span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="风险分级" width="96" align="center">
        <template #default="{ row }">
          <span class="reg-pill mono" :class="row.riskTier === 'HIGH' ? 'err' : row.riskTier === 'MEDIUM' ? 'amber' : 'ok'">
            {{ row.riskTier }}
          </span>
        </template>
      </el-table-column>

      <el-table-column label="健康态 / 延迟" width="145">
        <template #default="{ row }">
          <div class="cell-main">
            <span class="reg-pill" :class="healthTone(row.healthStatus)" style="width: fit-content">
              <i class="dot" />{{ row.healthStatus }}
            </span>
            <span class="cell-sub mono">{{ row.lastLatencyMs || 0 }} ms</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="上游微服务联动" min-width="155">
        <template #default="{ row }">
          <span class="mono" style="font-size: 12px; color: var(--reg-ink-mute)">
            {{ row.upstreamSummary || row.upstreamServices || '-' }}
          </span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="185" fixed="right" align="right">
        <template #default="{ row }">
          <div class="row-actions">
            <el-button link type="primary" :loading="probingCode === row.assetCode" @click="doProbe(row)">协议探活</el-button>
            <el-button v-if="canWrite" link type="primary" @click="openEditor(row)">编辑</el-button>
            <el-popconfirm v-if="canWrite" :title="`确认删除 AI 资产 ${row.assetName}？`" @confirm="doDelete(row)">
              <template #reference>
                <el-button link type="danger">删除</el-button>
              </template>
            </el-popconfirm>
          </div>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="尚未纳管 AI / MCP / A2A 资产，可点击上方「导入示例资产」快速体验" :image-size="64" />
      </template>
    </el-table>

    <!-- 居中模态框：注册 / 编辑 AI 资产 -->
    <el-dialog
      v-model="editorVisible"
      :title="form.isEdit ? `编辑 AI 资产 · ${form.assetCode}` : '注册 AI / MCP / A2A 资产'"
      width="720px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="form" label-position="top">
        <div class="form-grid-2">
          <el-form-item label="命名空间">
            <el-select v-model="form.namespaceId" style="width: 100%" :disabled="form.isEdit">
              <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
            </el-select>
          </el-form-item>
          <el-form-item label="资产类型">
            <el-select v-model="form.assetType" style="width: 100%">
              <el-option label="MCP Server (Streamable HTTP)" value="MCP_HTTP" />
              <el-option label="MCP Server (SSE)" value="MCP_SSE" />
              <el-option label="A2A Agent (Agent Card v1.0)" value="A2A_AGENT" />
              <el-option label="大模型端点池 (OpenAI-Compatible)" value="MODEL_ENDPOINT" />
            </el-select>
          </el-form-item>
          <el-form-item label="资产编码 (assetCode)">
            <el-input v-model="form.assetCode" :disabled="form.isEdit" placeholder="例如 mcp-order-tools" />
          </el-form-item>
          <el-form-item label="资产名称">
            <el-input v-model="form.assetName" placeholder="例如 订单履约 MCP 工具集" />
          </el-form-item>
          <el-form-item label="正式接入 URL (endpointUrl)">
            <el-input v-model="form.endpointUrl" placeholder="http://order-mcp:9100/mcp" />
          </el-form-item>
          <el-form-item label="健康探活 URL (可选)">
            <el-input v-model="form.healthUrl" placeholder="留空默认探测 endpointUrl" />
          </el-form-item>
          <el-form-item label="正式版本">
            <el-input v-model="form.version" placeholder="v1.0.0" />
          </el-form-item>
          <el-form-item label="风险分级 (审批护栏)">
            <el-select v-model="form.riskTier" style="width: 100%">
              <el-option label="LOW · 只读查询" value="LOW" />
              <el-option label="MEDIUM · 受控变更" value="MEDIUM" />
              <el-option label="HIGH · 高危写操作" value="HIGH" />
            </el-select>
          </el-form-item>
          <el-form-item label="灰度版本 / 灰度端点 (可选)">
            <el-input v-model="form.grayEndpointUrl" placeholder="http://order-mcp-canary:9100/mcp" />
          </el-form-item>
          <el-form-item label="灰度命中规则 (租户/标签)">
            <el-input v-model="form.grayRules" placeholder="tenant:vip01,tag:beta" />
          </el-form-item>
        </div>
        <div class="form-grid-2">
          <el-form-item label="语义能力标签 JSON 数组">
            <el-input v-model="form.capabilitiesJson" class="mono" placeholder='["order.audit","sre.triage"]' />
          </el-form-item>
          <el-form-item label="关联上游微服务 (逗号分隔)">
            <el-input v-model="form.upstreamServices" placeholder="order-service,ai-service" />
          </el-form-item>
        </div>
        <el-form-item label="资产描述">
          <el-input v-model="form.description" placeholder="说明该 MCP Server / Agent 提供的核心业务能力" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editorVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submitSave">保存 AI 资产</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：星枢内置标准 MCP Server JSON-RPC 2.0 沙箱 -->
    <el-dialog
      v-model="sandboxVisible"
      title="星枢自托管 MCP Server 实时沙箱 (POST /v1/ops/mcp)"
      width="780px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="sandbox-bar">
        <el-button size="small" @click="runMcpRpc('initialize', {})">1. initialize 握手</el-button>
        <el-button size="small" type="primary" plain @click="runMcpRpc('tools/list', {})">2. tools/list 发现 7 大工具</el-button>
        <el-select v-model="sandboxTool" size="small" style="width: 240px">
          <el-option label="inspect_cluster_overview" value="inspect_cluster_overview" />
          <el-option label="discover_ai_agents_and_mcp" value="discover_ai_agents_and_mcp" />
          <el-option label="query_control_plane_timeline" value="query_control_plane_timeline" />
          <el-option label="export_envoy_xds_snapshot" value="export_envoy_xds_snapshot" />
          <el-option label="simulate_blast_radius" value="simulate_blast_radius" />
        </el-select>
        <el-button size="small" type="primary" :loading="sandboxLoading" @click="runSelectedTool">3. 执行 tools/call</el-button>
      </div>
      <div style="margin: 10px 0">
        <div class="sb-lbl">调用参数 JSON (arguments)</div>
        <el-input v-model="sandboxArgs" type="textarea" :rows="3" class="mono" />
      </div>
      <div>
        <div class="sb-lbl">JSON-RPC 2.0 响应结果（全程经 ML-KEM-768 + ML-DSA-65 后量子隧道传输）</div>
        <pre class="sb-pre mono">{{ sandboxOutput || '// 点击上方按钮实时调用星枢内置 MCP Server 工具' }}</pre>
      </div>
      <template #footer>
        <el-button @click="sandboxVisible = false">关闭沙箱</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { registryApi, type AiAssetItem, type NamespaceItem } from '../api/registry'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  canWrite: boolean
}>()

const emit = defineEmits<{ (e: 'update:globalNs', v: string): void }>()

const loading = ref(false)
const saving = ref(false)
const seeding = ref(false)
const probingCode = ref('')
const assets = ref<AiAssetItem[]>([])
const typeFilter = ref('')
const keyword = ref('')

const editorVisible = ref(false)
const form = reactive({
  isEdit: false,
  namespaceId: 'prod',
  assetCode: '',
  assetName: '',
  assetType: 'MCP_HTTP' as AiAssetItem['assetType'],
  protocol: 'MCP-2025',
  endpointUrl: '',
  healthUrl: '',
  version: 'v1.0.0',
  grayVersion: '',
  grayEndpointUrl: '',
  grayRules: '',
  riskTier: 'LOW' as AiAssetItem['riskTier'],
  capabilitiesJson: '[]',
  toolsJson: '[]',
  upstreamServices: '',
  enabled: true,
  description: '',
})

const sandboxVisible = ref(false)
const sandboxLoading = ref(false)
const sandboxTool = ref('inspect_cluster_overview')
const sandboxArgs = ref('{"namespaceId":"prod"}')
const sandboxOutput = ref('')

const healthyCount = computed(() => assets.value.filter((a) => a.healthStatus === 'HEALTHY').length)
const filteredAssets = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return assets.value.filter((a) => {
    if (typeFilter.value) {
      if (typeFilter.value === 'MCP_HTTP') {
        if (a.assetType !== 'MCP_HTTP' && a.assetType !== 'MCP_SSE') return false
      } else if (a.assetType !== typeFilter.value) {
        return false
      }
    }
    if (kw) {
      const hay = `${a.assetCode} ${a.assetName} ${a.capabilitiesJson} ${a.toolsJson} ${a.description}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

function countByType(t: string) {
  return assets.value.filter((a) => a.assetType === t).length
}

function typeTone(t: string) {
  if (t.startsWith('MCP')) return 'violet'
  if (t === 'A2A_AGENT') return 'info'
  return 'amber'
}

function healthTone(s: string) {
  if (s === 'HEALTHY') return 'ok'
  if (s === 'DEGRADED') return 'amber'
  if (s === 'DOWN') return 'err'
  return 'neutral'
}

function parseCapList(raw: string): string[] {
  try {
    const parsed = JSON.parse(raw || '[]')
    return Array.isArray(parsed) ? parsed.map(String) : []
  } catch {
    return []
  }
}

async function loadAssets() {
  loading.value = true
  try {
    assets.value = await registryApi.listAiAssets(props.globalNs)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载 AI 资产失败')
  } finally {
    loading.value = false
  }
}

function openEditor(row: AiAssetItem | null) {
  if (!row) {
    Object.assign(form, {
      isEdit: false,
      namespaceId: props.globalNs || 'prod',
      assetCode: '',
      assetName: '',
      assetType: 'MCP_HTTP',
      protocol: 'MCP-2025',
      endpointUrl: '',
      healthUrl: '',
      version: 'v1.0.0',
      grayVersion: '',
      grayEndpointUrl: '',
      grayRules: '',
      riskTier: 'LOW',
      capabilitiesJson: '["domain.query"]',
      toolsJson: '[]',
      upstreamServices: '',
      enabled: true,
      description: '',
    })
  } else {
    Object.assign(form, { isEdit: true, ...row })
  }
  editorVisible.value = true
}

async function submitSave() {
  if (!form.assetCode.trim()) {
    ElMessage.warning('请填写资产编码 assetCode')
    return
  }
  saving.value = true
  try {
    await registryApi.saveAiAsset({
      namespaceId: form.namespaceId,
      assetCode: form.assetCode.trim(),
      assetName: form.assetName.trim() || form.assetCode.trim(),
      assetType: form.assetType,
      protocol: form.protocol,
      endpointUrl: form.endpointUrl.trim(),
      healthUrl: form.healthUrl.trim(),
      version: form.version.trim() || 'v1.0.0',
      grayVersion: form.grayEndpointUrl.trim() ? form.grayVersion || 'v2-canary' : '',
      grayEndpointUrl: form.grayEndpointUrl.trim(),
      grayRules: form.grayRules.trim(),
      riskTier: form.riskTier,
      capabilitiesJson: form.capabilitiesJson,
      toolsJson: form.toolsJson,
      upstreamServices: form.upstreamServices.trim(),
      enabled: form.enabled,
      description: form.description.trim(),
    })
    ElMessage.success('AI 资产已保存并纳入拓扑联动')
    editorVisible.value = false
    loadAssets()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function doProbe(row: AiAssetItem) {
  probingCode.value = row.assetCode
  try {
    const res = await registryApi.probeAiAsset(row.namespaceId, row.assetCode)
    ElMessage.success(`探活完成：${res.healthStatus} (${res.lastLatencyMs} ms)`)
    loadAssets()
  } catch (e: any) {
    ElMessage.error(e?.message || '协议探活失败')
  } finally {
    probingCode.value = ''
  }
}

async function doDelete(row: AiAssetItem) {
  try {
    await registryApi.deleteAiAsset(row.namespaceId, row.assetCode)
    ElMessage.success('已删除 AI 资产')
    loadAssets()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

async function doSeedDemo() {
  seeding.value = true
  try {
    const res = await registryApi.seedAiDemoAssets(props.globalNs || 'prod')
    ElMessage.success(`已导入 ${res.seeded} 项演示 AI / MCP / A2A 资产`)
    loadAssets()
  } catch (e: any) {
    ElMessage.error(e?.message || '导入失败')
  } finally {
    seeding.value = false
  }
}

function openMcpSandbox() {
  sandboxVisible.value = true
  sandboxOutput.value = ''
}

async function runMcpRpc(method: string, params: Record<string, any>) {
  sandboxLoading.value = true
  try {
    const res = await registryApi.callSelfMcp(method, params)
    sandboxOutput.value = JSON.stringify(res, null, 2)
  } catch (e: any) {
    sandboxOutput.value = `ERROR: ${e?.message || e}`
  } finally {
    sandboxLoading.value = false
  }
}

async function runSelectedTool() {
  let parsedArgs: Record<string, any> = {}
  try {
    parsedArgs = JSON.parse(sandboxArgs.value || '{}')
  } catch {
    ElMessage.warning('参数 JSON 格式不正确')
    return
  }
  await runMcpRpc('tools/call', { name: sandboxTool.value, arguments: parsedArgs })
}

watch(() => props.globalNs, () => loadAssets())
onMounted(() => loadAssets())
</script>

<style scoped lang="scss">
.form-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 16px;
}
.cap-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
  align-items: center;
}
.cap-tag {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: var(--reg-sunken);
  color: var(--reg-ink-body);
  border: 1px solid var(--reg-line);
}
.sandbox-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
  margin-bottom: 10px;
}
.sb-lbl {
  font-size: 12px;
  font-weight: 600;
  color: var(--reg-ink-mute);
  margin-bottom: 6px;
}
.sb-pre {
  margin: 0;
  padding: 12px 14px;
  max-height: 300px;
  overflow: auto;
  border-radius: 10px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.55;
}
</style>
