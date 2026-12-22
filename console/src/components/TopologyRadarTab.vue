<template>
  <div class="topo-stack">
    <!-- 上半区：四维全域拓扑图 + 点击节点实时爆炸半径推演 -->
    <div class="reg-card">
      <div class="list-toolbar" style="margin-bottom: 12px">
        <div class="toolbar-filters">
          <el-select :model-value="activeNs" style="width: 150px" @change="onNsSwitch">
            <el-option v-for="ns in namespaces" :key="ns.namespaceId" :label="ns.namespaceName" :value="ns.namespaceId" />
          </el-select>
          <el-select
            v-model="selectedNodeId"
            filterable
            clearable
            placeholder="选择任意节点推演变更爆炸半径..."
            style="width: 290px"
            @change="runBlastRadius"
          >
            <el-option v-for="n in graph?.nodes || []" :key="n.id" :label="`[${n.plane}] ${n.label}`" :value="n.id" />
          </el-select>
          <span class="reg-pill info mono">节点 {{ graph?.nodeCount ?? 0 }}</span>
          <span class="reg-pill violet mono">依赖边 {{ graph?.edgeCount ?? 0 }}</span>
        </div>
        <div class="toolbar-actions">
          <el-button @click="loadGraph">刷新拓扑</el-button>
          <el-button type="primary" :disabled="!selectedNodeId" :loading="simulating" @click="runBlastRadius">
            推演变更爆炸半径
          </el-button>
        </div>
      </div>

      <div class="topo-split">
        <!-- SVG 四维分层拓扑画布 -->
        <div class="topo-canvas-wrap">
          <svg v-if="layoutNodes.length" :viewBox="`0 0 ${svgWidth} ${svgHeight}`" class="topo-svg">
            <!-- 列标题泳道背景 -->
            <g v-for="(col, idx) in columns" :key="col.key">
              <rect
                :x="col.x - 16"
                y="8"
                :width="colWidth + 32"
                :height="svgHeight - 16"
                rx="12"
                fill="rgba(238,243,250,0.55)"
                stroke="#e2e8f2"
              />
              <text :x="col.x + colWidth / 2" y="30" text-anchor="middle" class="lane-title">
                {{ idx + 1 }}. {{ col.title }}
              </text>
            </g>

            <!-- 依赖连线 -->
            <g>
              <path
                v-for="(edge, i) in layoutEdges"
                :key="i"
                :d="edge.d"
                fill="none"
                :stroke="edge.impacted ? '#be2132' : '#b7c5dc'"
                :stroke-width="edge.impacted ? 2.2 : 1.3"
                :stroke-dasharray="edge.relation === 'WATCHES' ? '4 3' : undefined"
              />
            </g>

            <!-- 拓扑节点 -->
            <g
              v-for="node in layoutNodes"
              :key="node.id"
              class="topo-node"
              @click="selectAndSimulate(node.id)"
            >
              <rect
                :x="node.x"
                :y="node.y"
                :width="colWidth"
                height="46"
                rx="10"
                :fill="nodeFill(node)"
                :stroke="nodeStroke(node)"
                :stroke-width="node.id === selectedNodeId ? 2.4 : 1.2"
              />
              <circle :cx="node.x + 14" :cy="node.y + 18" r="4" :fill="healthDotColor(node.health)" />
              <text :x="node.x + 25" :y="node.y + 21" class="node-label">{{ trimLabel(node.label) }}</text>
              <text :x="node.x + 14" :y="node.y + 37" class="node-sub mono">{{ node.subType }} · {{ node.health }}</text>
            </g>
          </svg>
          <el-empty v-else description="当前命名空间暂无拓扑节点，请先注册微服务、前端或 AI 资产" :image-size="60" />
        </div>

        <!-- 右侧爆炸半径报告面板 -->
        <div class="blast-panel">
          <div class="blast-head">
            <h3>变更爆炸半径推演</h3>
            <span v-if="blast" class="reg-pill mono" :class="riskTone(blast.riskLevel)">
              {{ blast.riskLevel }} · {{ blast.riskScore }}/100
            </span>
          </div>

          <template v-if="blast">
            <div class="blast-target mono">{{ blast.targetNodeId }}</div>
            <div class="blast-kpis">
              <div class="b-kpi">
                <span class="b-num mono">{{ blast.impactedServiceCount }}</span>
                <span class="b-lbl">波及微服务</span>
              </div>
              <div class="b-kpi">
                <span class="b-num mono">{{ blast.impactedFrontendCount }}</span>
                <span class="b-lbl">波及前端端</span>
              </div>
              <div class="b-kpi">
                <span class="b-num mono">{{ blast.impactedAiAssetCount }}</span>
                <span class="b-lbl">波及 AI/MCP</span>
              </div>
              <div class="b-kpi">
                <span class="b-num mono">{{ blast.impactedInstanceCount }}</span>
                <span class="b-lbl">受影响实例</span>
              </div>
            </div>

            <div class="blast-sec">
              <div class="sec-t">直接影响节点 ({{ blast.directlyImpacted.length }})</div>
              <div class="node-chips">
                <span v-for="n in blast.directlyImpacted" :key="n.id" class="reg-pill err mono">{{ n.id }}</span>
                <span v-if="!blast.directlyImpacted.length" class="cell-sub">无直接上游消费者</span>
              </div>
            </div>

            <div class="blast-sec">
              <div class="sec-t">级联传递影响 ({{ blast.transitivelyImpacted.length }})</div>
              <div class="node-chips">
                <span v-for="n in blast.transitivelyImpacted" :key="n.id" class="reg-pill amber mono">{{ n.id }}</span>
                <span v-if="!blast.transitivelyImpacted.length" class="cell-sub">无二级级联影响</span>
              </div>
            </div>

            <div class="blast-sec">
              <div class="sec-t">SRE 变更防护建议</div>
              <ul class="rec-list">
                <li v-for="(r, idx) in blast.recommendations" :key="idx">{{ r }}</li>
              </ul>
            </div>
          </template>
          <el-empty v-else description="点击左侧拓扑图任意节点，立即计算变更前的直接与级联爆炸半径" :image-size="52" />
        </div>
      </div>
    </div>

    <!-- 下半区：控制面时间机器（Immutable Control-Plane Event Time-Machine） -->
    <div class="reg-card">
      <div class="list-toolbar" style="margin-bottom: 10px">
        <div class="toolbar-filters">
          <h3 style="margin: 0 8px 0 0; font-size: 15px">控制面时间机器 (Event Sourcing)</h3>
          <el-select v-model="planeFilter" style="width: 150px" @change="loadTimeline">
            <el-option label="全部平面" value="" />
            <el-option label="AI_ASSET · AI 资产" value="AI_ASSET" />
            <el-option label="FLAG · 特性开关" value="FLAG" />
            <el-option label="TRAFFIC · 流量策略" value="TRAFFIC" />
            <el-option label="SECURITY · 零信任身份" value="SECURITY" />
          </el-select>
          <el-input v-model="timelineKw" placeholder="筛选目标或事件摘要..." clearable style="width: 220px" @keyup.enter="loadTimeline" />
        </div>
        <div class="toolbar-actions">
          <el-button @click="openCloudEvents">导出 CloudEvents 1.0</el-button>
          <el-button @click="loadTimeline">刷新事件流</el-button>
        </div>
      </div>

      <el-table v-loading="loadingTimeline" :data="timeline" row-key="eventId" stripe size="small">
        <el-table-column prop="createTime" label="变更时间" width="165">
          <template #default="{ row }">
            <span class="mono" style="font-size: 12px">{{ String(row.createTime || '').replace('T', ' ').slice(0, 19) }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="plane" label="平面" width="110">
          <template #default="{ row }">
            <span class="reg-pill violet mono" style="height: 22px; font-size: 11px">{{ row.plane }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="eventType" label="事件类型" width="185">
          <template #default="{ row }">
            <span class="mono" style="font-weight: 600; font-size: 12px">{{ row.eventType }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="targetId" label="目标资产" width="210">
          <template #default="{ row }">
            <span class="mono" style="font-size: 12px">{{ row.targetId }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="summary" label="变更摘要" min-width="240" />
        <el-table-column prop="operator" label="操作人" width="105" />
      </el-table>
    </div>

    <!-- 居中模态框：CloudEvents 1.0 导出 -->
    <el-dialog
      v-model="ceVisible"
      title="控制面时间机器 · CloudEvents 1.0 标准事件载荷"
      width="740px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <pre class="ce-pre mono">{{ ceJson }}</pre>
      <template #footer>
        <el-button @click="ceVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type BlastRadiusReport,
  type NamespaceItem,
  type TimelineEventItem,
  type TopologyGraph,
  type TopologyNode,
} from '../api/registry'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
}>()
const emit = defineEmits<{ (e: 'update:globalNs', v: string): void }>()

const activeNs = computed(() => props.globalNs || 'prod')
const graph = ref<TopologyGraph | null>(null)
const selectedNodeId = ref('')
const simulating = ref(false)
const blast = ref<BlastRadiusReport | null>(null)

const loadingTimeline = ref(false)
const timeline = ref<TimelineEventItem[]>([])
const planeFilter = ref('')
const timelineKw = ref('')

const ceVisible = ref(false)
const ceJson = ref('')

const colWidth = 175
const columns = [
  { key: 'FRONTEND', title: '前端 / 终端', x: 24, planes: ['FRONTEND'] },
  { key: 'AI_ASSET', title: 'AI / MCP / Agent', x: 240, planes: ['AI_ASSET'] },
  { key: 'SERVICE', title: '后端微服务', x: 456, planes: ['SERVICE'] },
  { key: 'GOV', title: '配置 · 开关 · 策略', x: 672, planes: ['CONFIG', 'FLAG', 'POLICY'] },
]
const svgWidth = 880

interface PositionedNode extends TopologyNode {
  x: number
  y: number
}

const layoutNodes = computed<PositionedNode[]>(() => {
  if (!graph.value?.nodes?.length) return []
  const out: PositionedNode[] = []
  for (const col of columns) {
    const items = graph.value.nodes.filter((n) => col.planes.includes(n.plane))
    items.forEach((n, idx) => {
      out.push({ ...n, x: col.x, y: 48 + idx * 60 })
    })
  }
  return out
})

const svgHeight = computed(() => {
  const maxY = layoutNodes.value.reduce((acc, n) => Math.max(acc, n.y + 64), 260)
  return Math.max(300, maxY + 16)
})

const impactedSet = computed(() => {
  const s = new Set<string>()
  if (!blast.value) return s
  s.add(blast.value.targetNodeId)
  blast.value.directlyImpacted.forEach((n) => s.add(n.id))
  blast.value.transitivelyImpacted.forEach((n) => s.add(n.id))
  return s
})

const layoutEdges = computed(() => {
  if (!graph.value?.edges?.length) return []
  const byId = new Map(layoutNodes.value.map((n) => [n.id, n]))
  return graph.value.edges
    .map((e) => {
      const s = byId.get(e.source)
      const t = byId.get(e.target)
      if (!s || !t) return null
      const x1 = s.x <= t.x ? s.x + colWidth : s.x
      const y1 = s.y + 23
      const x2 = s.x <= t.x ? t.x : t.x + colWidth
      const y2 = t.y + 23
      const cx = (x1 + x2) / 2
      return {
        d: `M ${x1} ${y1} C ${cx} ${y1}, ${cx} ${y2}, ${x2} ${y2}`,
        relation: e.relation,
        impacted: impactedSet.value.has(e.source) && impactedSet.value.has(e.target),
      }
    })
    .filter(Boolean) as Array<{ d: string; relation: string; impacted: boolean }>
})

function nodeFill(n: TopologyNode) {
  if (n.id === selectedNodeId.value) return '#e6edff'
  if (blast.value?.directlyImpacted.some((d) => d.id === n.id)) return '#fdebed'
  if (blast.value?.transitivelyImpacted.some((d) => d.id === n.id)) return '#fff5de'
  return '#ffffff'
}

function nodeStroke(n: TopologyNode) {
  if (n.id === selectedNodeId.value) return '#2b45c5'
  if (blast.value?.directlyImpacted.some((d) => d.id === n.id)) return '#be2132'
  if (blast.value?.transitivelyImpacted.some((d) => d.id === n.id)) return '#d97706'
  return '#cfd9e8'
}

function healthDotColor(h: string) {
  if (h === 'HEALTHY' || h === 'ACTIVE') return '#008a46'
  if (h === 'DEGRADED') return '#d97706'
  if (h === 'DOWN') return '#be2132'
  return '#94a3b8'
}

function riskTone(level: string) {
  if (level === 'CRITICAL' || level === 'HIGH') return 'err'
  if (level === 'MEDIUM') return 'amber'
  return 'ok'
}

function trimLabel(s: string) {
  return s.length > 18 ? `${s.slice(0, 17)}…` : s
}

function onNsSwitch(v: string) {
  emit('update:globalNs', v)
}

async function loadGraph() {
  try {
    graph.value = await registryApi.getTopologyGraph(activeNs.value)
    if (selectedNodeId.value && !graph.value.nodes.some((n) => n.id === selectedNodeId.value)) {
      selectedNodeId.value = ''
      blast.value = null
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '加载拓扑图失败')
  }
}

async function selectAndSimulate(id: string) {
  selectedNodeId.value = id
  await runBlastRadius()
}

async function runBlastRadius() {
  if (!selectedNodeId.value) {
    blast.value = null
    return
  }
  simulating.value = true
  try {
    blast.value = await registryApi.simulateBlastRadius(activeNs.value, selectedNodeId.value)
  } catch (e: any) {
    ElMessage.error(e?.message || '爆炸半径推演失败')
  } finally {
    simulating.value = false
  }
}

async function loadTimeline() {
  loadingTimeline.value = true
  try {
    timeline.value = await registryApi.listTimeline(props.globalNs, planeFilter.value, timelineKw.value, 50)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载时间机器事件流失败')
  } finally {
    loadingTimeline.value = false
  }
}

async function openCloudEvents() {
  try {
    const events = await registryApi.listTimelineCloudEvents(props.globalNs, 20)
    ceJson.value = JSON.stringify(events, null, 2)
    ceVisible.value = true
  } catch (e: any) {
    ElMessage.error(e?.message || '导出 CloudEvents 失败')
  }
}

watch(() => props.globalNs, () => {
  loadGraph()
  loadTimeline()
})

onMounted(() => {
  loadGraph()
  loadTimeline()
})
</script>

<style scoped lang="scss">
.topo-stack {
  display: flex;
  flex-direction: column;
  gap: 16px;
}
.topo-split {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 330px;
  gap: 16px;
}
.topo-canvas-wrap {
  border: 1px solid var(--reg-line);
  border-radius: 14px;
  background: var(--reg-surface);
  overflow: auto;
  padding: 6px;
}
.topo-svg {
  width: 100%;
  min-width: 780px;
  display: block;
}
.lane-title {
  font-size: 12px;
  font-weight: 700;
  fill: #333c4e;
}
.topo-node {
  cursor: pointer;
}
.node-label {
  font-size: 12px;
  font-weight: 700;
  fill: #121a2b;
}
.node-sub {
  font-size: 10px;
  fill: #586274;
}
.blast-panel {
  border: 1px solid var(--reg-line);
  border-radius: 14px;
  padding: 16px;
  background: var(--reg-surface);
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.blast-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  h3 {
    margin: 0;
    font-size: 15px;
    font-weight: 700;
  }
}
.blast-target {
  font-size: 12px;
  padding: 6px 10px;
  border-radius: 8px;
  background: var(--reg-sunken);
  color: var(--reg-brand-deep);
  font-weight: 700;
}
.blast-kpis {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.b-kpi {
  background: var(--reg-sunken);
  border-radius: 10px;
  padding: 10px;
  display: flex;
  flex-direction: column;
  .b-num {
    font-size: 20px;
    font-weight: 800;
    color: var(--reg-ink);
  }
  .b-lbl {
    font-size: 11px;
    color: var(--reg-ink-mute);
  }
}
.blast-sec {
  display: flex;
  flex-direction: column;
  gap: 6px;
  .sec-t {
    font-size: 12px;
    font-weight: 700;
    color: var(--reg-ink-body);
  }
}
.node-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}
.rec-list {
  margin: 0;
  padding-left: 16px;
  font-size: 12px;
  color: var(--reg-ink-body);
  line-height: 1.55;
}
.ce-pre {
  margin: 0;
  padding: 14px;
  max-height: 440px;
  overflow: auto;
  border-radius: 10px;
  background: #0f172a;
  color: #e2e8f0;
  font-size: 12px;
}
</style>
