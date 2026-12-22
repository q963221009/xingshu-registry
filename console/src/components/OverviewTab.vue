<template>
  <div class="overview-wrap">
    <!-- 顶部全景指挥横幅 -->
    <section class="command-banner stagger-in">
      <QuantumCanvasBg :density="24" :interactive="false" />
      <div class="banner-inner">
        <div class="banner-left">
          <div class="health-ring">
            <svg viewBox="0 0 96 96">
              <circle cx="48" cy="48" r="40" fill="none" stroke="rgba(255,255,255,0.14)" stroke-width="7" />
              <circle
                cx="48"
                cy="48"
                r="40"
                fill="none"
                :stroke="overallHealthPct >= 90 ? '#2dd4bf' : overallHealthPct >= 60 ? '#fbbf24' : '#fb7185'"
                stroke-width="7"
                stroke-linecap="round"
                :stroke-dasharray="ringCircumference"
                :stroke-dashoffset="ringOffset"
                transform="rotate(-90 48 48)"
                style="transition: stroke-dashoffset 450ms cubic-bezier(0.16, 1, 0.3, 1)"
              />
            </svg>
            <div class="ring-text">
              <span class="ring-pct mono">{{ overallHealthPct }}%</span>
              <span class="ring-lbl">全域健康</span>
            </div>
          </div>

          <div class="banner-copy">
            <div class="banner-pills">
              <span class="b-pill emerald">
                <i class="b-dot" />
                {{ data?.clusterMode === 'STANDALONE' ? '单节点独立模式' : `动态多节点集群 · ${data?.clusterNodeCount ?? 1} 节点在线` }}
              </span>
              <span class="b-pill indigo">
                {{ data?.pqcMode === 'STRICT_PQC_ONLY' ? '抗量子严格单轨保护中' : '后量子加密隧道' }}
              </span>
            </div>
            <h2>星枢集群实时态势</h2>
            <p class="banner-meta mono">
              当前节点 {{ data?.nodeId || '-' }} · 运行 {{ formatUptime(data?.uptimeSec ?? 0) }} · 合并窗口 {{ data?.pushCoalesceMs ?? 180 }} ms
            </p>
          </div>
        </div>

        <div class="banner-kpis">
          <button class="kpi-tile" @click="$emit('navigate', { tab: 'services' })">
            <span class="kpi-label">后端健康实例</span>
            <span class="kpi-num mono">{{ fmt(data?.healthyInstanceCount) }}<small>/{{ fmt(data?.instanceCount) }}</small></span>
            <span class="kpi-sub">托管 {{ fmt(data?.serviceCount) }} 个微服务</span>
          </button>

          <button class="kpi-tile" @click="$emit('navigate', { tab: 'frontend' })">
            <span class="kpi-label">前端微应用探活</span>
            <span class="kpi-num mono">{{ fmt(data?.frontendHealthyCount) }}<small>/{{ fmt(data?.frontendAppCount) }}</small></span>
            <span class="kpi-sub">微前端与独立多端纳管</span>
          </button>

          <button class="kpi-tile" @click="$emit('navigate', { tab: 'configs' })">
            <span class="kpi-label">抗量子密文配置</span>
            <span class="kpi-num mono">{{ fmt(data?.encryptedConfigCount) }}<small>/{{ fmt(data?.configCount) }}</small></span>
            <span class="kpi-sub">ML-KEM-768 加密落库</span>
          </button>

          <button class="kpi-tile" @click="$emit('refresh')">
            <span class="kpi-label">集群 gRPC 活跃流</span>
            <span class="kpi-num mono">{{ fmt(data?.clusterTotalGrpcStreams ?? data?.activeWsSessions) }}</span>
            <span class="kpi-sub">本节点承载 {{ fmt(data?.activeWsSessions) }} 条</span>
          </button>
        </div>
      </div>
    </section>

    <!-- v2.0 新一代控制面四维能力快览带 -->
    <section class="v2-hub-band stagger-in" style="animation-delay: 30ms">
      <button class="v2-hub-tile" @click="$emit('navigate', { tab: 'aiMesh' })">
        <div class="reg-tile violet"><el-icon><MagicStick /></el-icon></div>
        <div class="v2-meta">
          <div class="v2-title">AI / MCP & A2A 资产平面</div>
          <div class="v2-sub mono">{{ fmt(data?.aiAssetCount) }} 项资产 · 内置 MCP Server</div>
        </div>
      </button>
      <button class="v2-hub-tile" @click="$emit('navigate', { tab: 'governance' })">
        <div class="reg-tile blue"><el-icon><Connection /></el-icon></div>
        <div class="v2-meta">
          <div class="v2-title">OpenFeature 特性开关</div>
          <div class="v2-sub mono">{{ fmt(data?.featureFlagCount) }} 个开关 · SHA-256 灰度分桶</div>
        </div>
      </button>
      <button class="v2-hub-tile" @click="$emit('navigate', { tab: 'governance' })">
        <div class="reg-tile cyan"><el-icon><Connection /></el-icon></div>
        <div class="v2-meta">
          <div class="v2-title">流量策略 · Envoy xDS v3</div>
          <div class="v2-sub mono">{{ fmt(data?.trafficPolicyCount) }} 条策略 · CDS/EDS/RDS</div>
        </div>
      </button>
      <button class="v2-hub-tile" @click="$emit('navigate', { tab: 'topology' })">
        <div class="reg-tile green"><el-icon><FolderOpened /></el-icon></div>
        <div class="v2-meta">
          <div class="v2-title">全域拓扑 · 爆炸半径 · SVID</div>
          <div class="v2-sub mono">CA {{ data?.pqcSpiffeCa?.dsaKeyId || 'ML-DSA-65' }} · 时间机器</div>
        </div>
      </button>
    </section>

    <!-- 集群在线成员拓扑（点击卡片可查看节点明细） -->
    <section class="reg-card stagger-in" style="animation-delay: 50ms" v-if="data?.clusterNodes?.length">
      <div class="section-head">
        <div class="title-group">
          <div class="reg-tile green"><el-icon><Connection /></el-icon></div>
          <div>
            <h3>
              {{ data.clusterMode === 'STANDALONE' ? '单节点运行实况' : `集群在线成员拓扑（${data.clusterNodes.length} 节点在线）` }}
            </h3>
            <span class="hint">点击任意节点卡片查看详细负载、流连接与运行时参数</span>
          </div>
        </div>
        <el-button size="small" @click="$emit('refresh')">刷新集群视图</el-button>
      </div>

      <div class="cluster-grid">
        <div
          v-for="node in data.clusterNodes"
          :key="node.nodeId"
          class="node-card"
          :class="{ isSelf: node.self }"
          @click="openNodeDetail(node)"
        >
          <div class="node-left">
            <div class="node-head">
              <span class="mono node-id" :title="node.nodeId">{{ node.nodeId }}</span>
              <span class="reg-pill ok"><i class="dot pulse" />{{ node.self ? '当前节点' : '在线' }}</span>
            </div>
            <div class="node-addr mono">{{ node.podIp }}:{{ node.grpcPort }} · 已运行 {{ formatUptime(node.uptimeSec) }}</div>
            <div class="node-metrics mono">
              <span>gRPC 流 <strong>{{ node.activeGrpcStreams }}</strong></span>
              <span>服务 <strong>{{ node.serviceCount }}</strong></span>
              <span>实例 <strong>{{ node.healthyInstanceCount }}/{{ node.instanceCount }}</strong></span>
            </div>
          </div>

          <div class="heap-ring" :title="`JVM 堆内存 ${node.heapUsedMb} / ${node.heapMaxMb} MB`">
            <svg viewBox="0 0 56 56">
              <circle cx="28" cy="28" r="22" fill="none" stroke="#dce5f2" stroke-width="5" />
              <circle
                cx="28"
                cy="28"
                r="22"
                fill="none"
                :stroke="nodeHeapPct(node) > 80 ? '#d97706' : '#2b45c5'"
                stroke-width="5"
                stroke-linecap="round"
                :stroke-dasharray="138.2"
                :stroke-dashoffset="138.2 * (1 - nodeHeapPct(node) / 100)"
                transform="rotate(-90 28 28)"
              />
            </svg>
            <span class="heap-pct mono">{{ nodeHeapPct(node) }}%</span>
            <span class="heap-lbl">堆内存</span>
          </div>
        </div>
      </div>
    </section>

    <!-- 下区双栏：左「吞吐与引擎遥测」 + 右「命名空间隔离域」 -->
    <div class="split-grid">
      <div class="reg-card stagger-in" style="animation-delay: 90ms">
        <div class="section-head">
          <div class="title-group">
            <div class="reg-tile violet"><el-icon><MagicStick /></el-icon></div>
            <div>
              <h3>核心引擎吞吐与容灾效能</h3>
              <span class="hint">无锁快照读视图、变更合并防风暴与推空保护统计</span>
            </div>
          </div>
          <span class="reg-pill" :class="data?.dbReady ? 'ok' : 'warn'">
            <i class="dot" />{{ data?.dbReady ? 'PostgreSQL 就绪' : '内存降级模式' }}
          </span>
        </div>

        <div class="telemetry-bars">
          <div class="t-row">
            <div class="t-head">
              <span>推送风暴合并节省率</span>
              <strong class="mono">{{ (data?.pushCoalesceSavedPct ?? 0).toFixed(1) }}%</strong>
            </div>
            <div class="meter-track"><div class="meter-fill violet" :style="{ width: Math.min(100, data?.pushCoalesceSavedPct ?? 0) + '%' }" /></div>
          </div>
          <div class="t-row">
            <div class="t-head">
              <span>本节点 JVM 堆水位</span>
              <strong class="mono">{{ data?.heapUsedMb ?? 0 }} / {{ data?.heapMaxMb ?? 0 }} MB ({{ heapRatio }}%)</strong>
            </div>
            <div class="meter-track"><div class="meter-fill blue" :style="{ width: heapRatio + '%' }" /></div>
          </div>
        </div>

        <div class="kv-grid">
          <div class="kv-cell"><span class="k">累计注册 / 摘除</span><span class="v mono">{{ fmt(data?.registerTotal) }} / {{ fmt(data?.deregisterTotal) }}</span></div>
          <div class="kv-cell"><span class="k">累计心跳续约</span><span class="v mono">{{ fmt(data?.heartbeatTotal) }} 次</span></div>
          <div class="kv-cell"><span class="k">服务发现读次数</span><span class="v mono">{{ fmt(data?.discoverReadTotal) }} 次</span></div>
          <div class="kv-cell"><span class="k">推送帧 / 保护触发</span><span class="v mono">{{ fmt(data?.pushFramesDelivered) }} / {{ fmt(data?.protectTriggeredTotal) }}</span></div>
          <div class="kv-cell"><span class="k">配置发布 / 读取</span><span class="v mono">{{ fmt(data?.configPublishTotal) }} / {{ fmt(data?.configReadTotal) }}</span></div>
          <div class="kv-cell"><span class="k">纳管账号数</span><span class="v mono">{{ fmt(data?.userCount) }} 人</span></div>
        </div>
      </div>

      <div class="reg-card stagger-in" style="animation-delay: 130ms">
        <div class="section-head">
          <div class="title-group">
            <div class="reg-tile blue"><el-icon><FolderOpened /></el-icon></div>
            <div>
              <h3>命名空间隔离域</h3>
              <span class="hint">点击空间快捷直达对应服务或配置列表</span>
            </div>
          </div>
          <el-button v-if="canWrite" type="primary" size="small" @click="openNsDialog(null)">新建空间</el-button>
        </div>

        <el-table :data="namespaces" size="small" stripe>
          <el-table-column label="命名空间" min-width="155">
            <template #default="{ row }">
              <div class="cell-main">
                <div class="cell-title-row">
                  <span class="cell-title">{{ row.namespaceName }}</span>
                </div>
                <span class="cell-sub mono">{{ row.namespaceId }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="服务" width="66" align="right">
            <template #default="{ row }">
              <el-button link type="primary" class="mono" @click="jumpNs('services', row.namespaceId)">
                {{ row.serviceCount }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column label="配置" width="66" align="right">
            <template #default="{ row }">
              <el-button link type="primary" class="mono" @click="jumpNs('configs', row.namespaceId)">
                {{ row.configCount }}
              </el-button>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="140" align="right">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button link type="primary" size="small" @click="jumpNs('configs', row.namespaceId)">进入</el-button>
                <el-button v-if="canWrite" link type="primary" size="small" @click="openNsDialog(row)">编辑</el-button>
                <el-popconfirm
                  v-if="canWrite && !isBuiltInNs(row.namespaceId)"
                  :title="`确认删除自定义命名空间 ${row.namespaceId}？（仅空空间可删）`"
                  @confirm="removeNamespace(row.namespaceId)"
                >
                  <template #reference>
                    <el-button link type="danger" size="small">删除</el-button>
                  </template>
                </el-popconfirm>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <!-- 居中模态框：新建 / 编辑命名空间 -->
    <el-dialog
      v-model="nsDialogVisible"
      :title="nsForm.isEdit ? `编辑命名空间 · ${nsForm.namespaceId}` : '新建命名空间'"
      width="440px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="nsForm" label-position="top">
        <el-form-item label="命名空间标识">
          <el-input v-model="nsForm.namespaceId" :disabled="nsForm.isEdit" placeholder="例如 staging 或 uat" />
        </el-form-item>
        <el-form-item label="显示名称">
          <el-input v-model="nsForm.namespaceName" placeholder="例如 预发布环境 (staging)" />
        </el-form-item>
        <el-form-item label="用途说明">
          <el-input v-model="nsForm.description" type="textarea" :rows="2" placeholder="可选描述" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nsDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creatingNs" @click="submitNamespace">保存命名空间</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：集群节点详情 -->
    <el-dialog
      v-model="nodeDetailVisible"
      :title="`集群节点详情 · ${activeNode?.nodeId || ''}`"
      width="560px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div v-if="activeNode" class="node-detail-grid">
        <div class="nd-row"><span class="k">节点标识</span><span class="v mono">{{ activeNode.nodeId }}</span></div>
        <div class="nd-row"><span class="k">通信地址</span><span class="v mono">{{ activeNode.podIp }}:{{ activeNode.grpcPort }}</span></div>
        <div class="nd-row"><span class="k">运行状态</span><span class="v"><span class="reg-pill ok"><i class="dot" />{{ activeNode.self ? '当前响应节点' : '集群健康在线' }}</span></span></div>
        <div class="nd-row"><span class="k">连续运行时长</span><span class="v mono">{{ formatUptime(activeNode.uptimeSec) }}</span></div>
        <div class="nd-row"><span class="k">承载 gRPC 长连接</span><span class="v mono">{{ activeNode.activeGrpcStreams }} 条</span></div>
        <div class="nd-row"><span class="k">本地视图服务 / 实例</span><span class="v mono">{{ activeNode.serviceCount }} 服务 · {{ activeNode.healthyInstanceCount }}/{{ activeNode.instanceCount }} 实例</span></div>
        <div class="nd-row"><span class="k">JVM 堆内存占用</span><span class="v mono">{{ activeNode.heapUsedMb }} / {{ activeNode.heapMaxMb }} MB ({{ nodeHeapPct(activeNode) }}%)</span></div>
        <div class="nd-row"><span class="k">最近心跳上报</span><span class="v mono">{{ formatRelativeMs(activeNode.lastHeartbeatMs) }}</span></div>
      </div>
      <template #footer>
        <el-button @click="copyNodeAddr">复制节点地址</el-button>
        <el-button type="primary" @click="nodeDetailVisible = false; $emit('navigate', { tab: 'services' })">前往微服务治理</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { Connection, FolderOpened, MagicStick } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import QuantumCanvasBg from './QuantumCanvasBg.vue'
import { registryApi, type ClusterNodeItem, type NamespaceItem, type OverviewMetrics } from '../api/registry'
import { copyText, formatRelativeMs } from '../utils/diff'

const props = defineProps<{
  data: OverviewMetrics | null
  namespaces: NamespaceItem[]
  canWrite: boolean
}>()

const emit = defineEmits<{
  (e: 'refresh'): void
  (e: 'navigate', payload: { tab: 'services' | 'frontend' | 'aiMesh' | 'configs' | 'governance' | 'topology' | 'security'; namespaceId?: string; keyword?: string }): void
}>()

const nsDialogVisible = ref(false)
const creatingNs = ref(false)
const nsForm = reactive({ isEdit: false, namespaceId: '', namespaceName: '', description: '' })

const nodeDetailVisible = ref(false)
const activeNode = ref<ClusterNodeItem | null>(null)

const ringCircumference = 2 * Math.PI * 40
const overallHealthPct = computed(() => {
  const total = (props.data?.instanceCount ?? 0) + (props.data?.frontendAppCount ?? 0)
  if (total <= 0) return 100
  const ok = (props.data?.healthyInstanceCount ?? 0) + (props.data?.frontendHealthyCount ?? 0)
  return Math.round((ok / total) * 100)
})
const ringOffset = computed(() => ringCircumference * (1 - overallHealthPct.value / 100))

const heapRatio = computed(() => {
  const max = props.data?.heapMaxMb ?? 1
  return Math.min(100, Math.round(((props.data?.heapUsedMb ?? 0) / Math.max(1, max)) * 100))
})

function isBuiltInNs(id: string) {
  return id === 'public' || id === 'dev' || id === 'prod'
}

function nodeHeapPct(n: ClusterNodeItem) {
  return Math.min(100, Math.round(((n.heapUsedMb || 0) / Math.max(1, n.heapMaxMb || 1)) * 100))
}

function fmt(n?: number) {
  return (n ?? 0).toLocaleString('en-US')
}

function formatUptime(sec: number) {
  const d = Math.floor(sec / 86400)
  const h = Math.floor((sec % 86400) / 3600)
  const m = Math.floor((sec % 3600) / 60)
  return d > 0 ? `${d}天 ${h}时 ${m}分` : `${h}时 ${m}分 ${sec % 60}秒`
}

function jumpNs(tab: 'services' | 'configs', namespaceId: string) {
  emit('navigate', { tab, namespaceId })
}

function openNodeDetail(node: ClusterNodeItem) {
  activeNode.value = node
  nodeDetailVisible.value = true
}

function copyNodeAddr() {
  if (!activeNode.value) return
  copyText(`${activeNode.value.podIp}:${activeNode.value.grpcPort}`, '已复制节点地址')
}

function openNsDialog(row: NamespaceItem | null) {
  if (!row) {
    Object.assign(nsForm, { isEdit: false, namespaceId: '', namespaceName: '', description: '' })
  } else {
    Object.assign(nsForm, {
      isEdit: true,
      namespaceId: row.namespaceId,
      namespaceName: row.namespaceName,
      description: row.description || '',
    })
  }
  nsDialogVisible.value = true
}

async function submitNamespace() {
  if (!nsForm.namespaceId.trim() || !nsForm.namespaceName.trim()) {
    ElMessage.warning('请填写完整的命名空间标识与显示名称')
    return
  }
  creatingNs.value = true
  try {
    await registryApi.createNamespace({
      namespaceId: nsForm.namespaceId.trim(),
      namespaceName: nsForm.namespaceName.trim(),
      description: nsForm.description.trim(),
    })
    ElMessage.success(nsForm.isEdit ? '命名空间已更新' : '命名空间已创建')
    nsDialogVisible.value = false
    emit('refresh')
  } catch (e: any) {
    ElMessage.error(e?.message || '保存命名空间失败')
  } finally {
    creatingNs.value = false
  }
}

async function removeNamespace(namespaceId: string) {
  try {
    await registryApi.deleteNamespace(namespaceId)
    ElMessage.success(`已删除命名空间 ${namespaceId}`)
    emit('refresh')
  } catch (e: any) {
    ElMessage.error(e?.message || '删除命名空间失败')
  }
}
</script>

<style scoped lang="scss">
.overview-wrap {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.v2-hub-band {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.v2-hub-tile {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  text-align: left;
  cursor: pointer;
  background: var(--reg-surface);
  border: 1px solid var(--reg-line);
  border-radius: 14px;
  box-shadow: var(--reg-shadow-subtle);
  transition: transform 180ms cubic-bezier(0.22, 0.61, 0.36, 1), border-color 180ms ease-out, box-shadow 180ms ease-out;
  &:hover {
    transform: translateY(-2px);
    border-color: rgba(43, 69, 197, 0.32);
    box-shadow: var(--reg-shadow-raised);
  }
}

.v2-meta {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.v2-title {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--reg-ink);
}

.v2-sub {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

@media (max-width: 1100px) {
  .v2-hub-band {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

.command-banner {
  position: relative;
  border-radius: 16px;
  overflow: hidden;
  background: linear-gradient(125deg, #0b1428 0%, #142654 55%, #0d3a42 100%);
  color: #f8fafc;
  padding: 22px 26px;
}

.banner-inner {
  position: relative;
  z-index: 2;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  flex-wrap: wrap;
}

.banner-left {
  display: flex;
  align-items: center;
  gap: 20px;
}

.health-ring {
  position: relative;
  width: 88px;
  height: 88px;
  flex-shrink: 0;
  svg { width: 100%; height: 100%; display: block; }
  .ring-text {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
  }
  .ring-pct { font-size: 19px; font-weight: 700; color: #ffffff; line-height: 1.1; }
  .ring-lbl { font-size: 11px; color: #94a3b8; margin-top: 2px; }
}

.banner-copy {
  h2 {
    margin: 7px 0 5px;
    font-size: 21px;
    font-weight: 700;
    letter-spacing: -0.015em;
    color: #ffffff;
  }
  .banner-meta {
    margin: 0;
    font-size: 12px;
    color: #94a3b8;
  }
}

.banner-pills {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.b-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  &.emerald {
    background: rgba(45, 212, 191, 0.16);
    color: #5eead4;
    border: 1px solid rgba(45, 212, 191, 0.32);
    .b-dot { width: 7px; height: 7px; border-radius: 999px; background: #2dd4bf; box-shadow: 0 0 8px #2dd4bf; }
  }
  &.indigo {
    background: rgba(96, 165, 250, 0.16);
    color: #bfdbfe;
    border: 1px solid rgba(96, 165, 250, 0.28);
  }
}

.banner-kpis {
  display: grid;
  grid-template-columns: repeat(4, minmax(148px, 1fr));
  gap: 12px;
  flex: 1;
  max-width: 720px;
}

.kpi-tile {
  text-align: left;
  padding: 13px 15px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.14);
  backdrop-filter: blur(8px);
  color: #ffffff;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 4px;
  transition: transform 160ms cubic-bezier(0.16, 1, 0.3, 1), background-color 160ms ease-out, border-color 160ms ease-out;
  &:hover {
    transform: translateY(-2px);
    background: rgba(255, 255, 255, 0.14);
    border-color: rgba(45, 212, 191, 0.45);
  }
  .kpi-label { font-size: 12px; color: #cbd5e1; }
  .kpi-num {
    font-size: 23px;
    font-weight: 700;
    line-height: 1.1;
    small { font-size: 13px; font-weight: 500; color: #94a3b8; margin-left: 2px; }
  }
  .kpi-sub { font-size: 11.5px; color: #94a3b8; }
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
  flex-wrap: wrap;
}

.title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  h3 { margin: 0; font-size: 15.5px; font-weight: 700; color: var(--reg-ink); }
  .hint { font-size: 12px; color: var(--reg-ink-mute); }
}

.cluster-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
  gap: 14px;
}

.node-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 15px 17px;
  border-radius: 12px;
  background: #f7faff;
  border: 1px solid var(--reg-line);
  cursor: pointer;
  transition: transform 160ms cubic-bezier(0.16, 1, 0.3, 1), border-color 160ms ease-out, box-shadow 160ms ease-out;
  &:hover {
    transform: translateY(-2px);
    border-color: rgba(43, 69, 197, 0.38);
    box-shadow: var(--reg-shadow-raised);
  }
  &.isSelf {
    background: linear-gradient(135deg, #f3f7ff 0%, #eefaf6 100%);
    border-color: rgba(15, 118, 110, 0.34);
  }
}

.node-left {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.node-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.node-id {
  font-size: 13px;
  font-weight: 700;
  color: var(--reg-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node-addr {
  font-size: 12px;
  color: var(--reg-ink-mute);
}

.node-metrics {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  font-size: 12px;
  color: var(--reg-ink-body);
}

.heap-ring {
  position: relative;
  width: 56px;
  height: 56px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  svg { position: absolute; inset: 0; width: 100%; height: 100%; }
  .heap-pct { font-size: 12px; font-weight: 700; color: var(--reg-ink); line-height: 1; }
  .heap-lbl { font-size: 9.5px; color: var(--reg-ink-mute); margin-top: 2px; }
}

.split-grid {
  display: grid;
  grid-template-columns: 1.08fr 1fr;
  gap: 16px;
}

.telemetry-bars {
  display: flex;
  flex-direction: column;
  gap: 12px;
  margin-bottom: 14px;
}

.t-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.t-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12.5px;
  color: var(--reg-ink-body);
}

.meter-track {
  height: 7px;
  border-radius: 999px;
  background: var(--reg-sunken);
  overflow: hidden;
}

.meter-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 260ms cubic-bezier(0.16, 1, 0.3, 1);
  &.blue { background: #2b45c5; }
  &.violet { background: #6b3ee8; }
}

.kv-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
}

.kv-cell {
  background: var(--reg-sunken);
  border-radius: 10px;
  padding: 11px 13px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  .k { font-size: 11.5px; color: var(--reg-ink-mute); }
  .v { font-size: 13.5px; font-weight: 700; color: var(--reg-ink); }
}

.node-detail-grid {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  overflow: hidden;
  .nd-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    padding: 11px 14px;
    border-bottom: 1px solid var(--reg-line);
    font-size: 13px;
    &:last-child { border-bottom: 0; }
    &:nth-child(odd) { background: #f8fafd; }
    .k { color: var(--reg-ink-mute); font-weight: 600; flex-shrink: 0; }
    .v { color: var(--reg-ink); font-weight: 600; text-align: right; word-break: break-all; }
  }
}

@media (max-width: 1200px) {
  .banner-kpis { grid-template-columns: repeat(2, minmax(0, 1fr)); max-width: none; }
  .split-grid { grid-template-columns: 1fr; }
  .kv-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
