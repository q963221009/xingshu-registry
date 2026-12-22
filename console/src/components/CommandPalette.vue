<template>
  <el-dialog
    :model-value="modelValue"
    width="640px"
    align-center
    append-to-body
    destroy-on-close
    :show-close="false"
    class="dwl-center-dialog cmd-dialog"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
    @opened="onOpened"
  >
    <div class="cmd-search-bar">
      <el-icon class="cmd-search-icon"><Search /></el-icon>
      <input
        ref="inputRef"
        v-model="query"
        class="cmd-input"
        placeholder="搜索后端服务、前端应用、配置 Data ID 或功能页面..."
        @keydown.down.prevent="move(1)"
        @keydown.up.prevent="move(-1)"
        @keydown.enter.prevent="chooseCurrent"
      />
      <kbd class="cmd-kbd mono">ESC</kbd>
    </div>

    <div v-if="loading" class="cmd-loading">正在索引全集群资源...</div>
    <div v-else-if="!filtered.length" class="cmd-empty">
      未找到与 “{{ query }}” 匹配的服务、配置或前端应用
    </div>
    <div v-else class="cmd-list">
      <button
        v-for="(item, idx) in filtered"
        :key="item.uid"
        class="cmd-item"
        :class="{ active: idx === cursor }"
        @mouseenter="cursor = idx"
        @click="selectItem(item)"
      >
        <span class="cmd-badge" :class="item.tone">{{ item.kindLabel }}</span>
        <div class="cmd-main">
          <div class="cmd-title mono">{{ item.title }}</div>
          <div class="cmd-sub">{{ item.subtitle }}</div>
        </div>
        <span class="cmd-meta mono">{{ item.meta }}</span>
      </button>
    </div>

    <div class="cmd-foot">
      <span><kbd class="cmd-kbd mono">↑</kbd><kbd class="cmd-kbd mono">↓</kbd> 选择</span>
      <span><kbd class="cmd-kbd mono">↵</kbd> 直达目标</span>
      <span class="mono" style="margin-left: auto">共命中 {{ filtered.length }} 项</span>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { registryApi } from '../api/registry'

export interface CommandTarget {
  tab: 'overview' | 'services' | 'frontend' | 'aiMesh' | 'configs' | 'governance' | 'topology' | 'security'
  namespaceId?: string
  keyword?: string
}

interface CmdItem {
  uid: string
  kindLabel: string
  tone: 'blue' | 'green' | 'cyan' | 'amber' | 'violet'
  title: string
  subtitle: string
  meta: string
  searchHay: string
  target: CommandTarget
}

const props = defineProps<{
  modelValue: boolean
  canWrite: boolean
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'jump', target: CommandTarget): void
}>()

const inputRef = ref<HTMLInputElement | null>(null)
const query = ref('')
const loading = ref(false)
const cursor = ref(0)
const catalog = ref<CmdItem[]>([])

const navItems = computed<CmdItem[]>(() => {
  const base: CmdItem[] = [
    { uid: 'nav-ov', kindLabel: '导航', tone: 'blue', title: '态势总览', subtitle: '集群拓扑、健康度仪表与命名空间隔离域', meta: 'Overview', searchHay: '态势总览 overview 集群 拓扑 命名空间', target: { tab: 'overview' } },
    { uid: 'nav-svc', kindLabel: '导航', tone: 'green', title: '后端微服务治理', subtitle: 'gRPC 实时注册实例、摘流、调权与元数据治理', meta: 'Services', searchHay: '后端微服务治理 services 实例 摘流 权重', target: { tab: 'services' } },
    { uid: 'nav-fe', kindLabel: '导航', tone: 'cyan', title: '前端微应用纳管', subtitle: '微前端子应用与多端主动探活、灰度路由清单', meta: 'Frontend', searchHay: '前端微应用纳管 frontend manifest 灰度 探活', target: { tab: 'frontend' } },
    { uid: 'nav-ai', kindLabel: '导航', tone: 'violet', title: 'AI / MCP & A2A 资产平面', subtitle: 'MCP Server、A2A Agent 协议探活、能力发现与内置 MCP 沙箱', meta: 'AI Mesh', searchHay: 'ai mcp agent a2a 模型 沙箱 资产', target: { tab: 'aiMesh' } },
    { uid: 'nav-cfg', kindLabel: '导航', tone: 'amber', title: '抗量子配置中心', subtitle: 'ML-KEM-768 加密落库、双轨灰度、监听 MD5 一致性与回滚', meta: 'Configs', searchHay: '抗量子配置中心 configs yaml 加密 灰度 监听 回滚', target: { tab: 'configs' } },
    { uid: 'nav-gov', kindLabel: '导航', tone: 'blue', title: '流量治理 · OpenFeature · PQC-SVID', subtitle: 'OpenFeature 特性开关、流量策略、Envoy xDS v3 与 ML-DSA-65 CA', meta: 'Governance', searchHay: '流量 openfeature flags xds envoy spiffe svid 零信任', target: { tab: 'governance' } },
    { uid: 'nav-topo', kindLabel: '导航', tone: 'green', title: '全域拓扑 · 爆炸半径 · 时间机器', subtitle: '四维依赖图谱、变更爆炸半径推演与 CloudEvents 1.0 事件回放', meta: 'Topology', searchHay: '拓扑 topology 爆炸半径 blast radius 时间机器 timeline cloudevents', target: { tab: 'topology' } },
  ]
  if (props.canWrite) {
    base.push({
      uid: 'nav-sec', kindLabel: '导航', tone: 'violet', title: '用户与安全中心', subtitle: '独立 RBAC 权限管理、后量子单轨态势与审计日志', meta: 'Security', searchHay: '用户与安全中心 security rbac 审计 密码', target: { tab: 'security' },
    })
  }
  return base
})

const filtered = computed(() => {
  const q = query.value.trim().toLowerCase()
  const merged = [...navItems.value, ...catalog.value]
  if (!q) return merged.slice(0, 14)
  return merged.filter((it) => it.searchHay.includes(q)).slice(0, 20)
})

watch(filtered, () => {
  cursor.value = 0
})

async function onOpened() {
  query.value = ''
  cursor.value = 0
  await nextTick()
  inputRef.value?.focus()
  await loadCatalog()
}

async function loadCatalog() {
  loading.value = true
  try {
    const [svcs, apps, cfgs] = await Promise.all([
      registryApi.listServices('', '').catch(() => []),
      registryApi.listFrontendApps('', '', '').catch(() => []),
      registryApi.listConfigs('', '', '', true).catch(() => []),
    ])
    const items: CmdItem[] = []
    for (const s of svcs) {
      items.push({
        uid: `svc-${s.namespaceId}-${s.groupName}-${s.serviceName}`,
        kindLabel: '微服务',
        tone: 'green',
        title: s.serviceName,
        subtitle: `命名空间 ${s.namespaceId} · 分组 ${s.groupName}`,
        meta: `${s.healthyCount}/${s.totalCount} 健康`,
        searchHay: `${s.serviceName} ${s.namespaceId} ${s.groupName} 服务`.toLowerCase(),
        target: { tab: 'services', namespaceId: s.namespaceId, keyword: s.serviceName },
      })
    }
    for (const a of apps) {
      items.push({
        uid: `fe-${a.namespaceId}-${a.appCode}`,
        kindLabel: '前端',
        tone: 'cyan',
        title: `${a.appName} (${a.appCode})`,
        subtitle: `${a.entryUrl || '-'} · ${a.version}`,
        meta: a.healthStatus,
        searchHay: `${a.appName} ${a.appCode} ${a.entryUrl} ${a.namespaceId}`.toLowerCase(),
        target: { tab: 'frontend', namespaceId: a.namespaceId, keyword: a.appCode },
      })
    }
    for (const c of cfgs) {
      items.push({
        uid: `cfg-${c.namespaceId}-${c.groupName}-${c.dataId}`,
        kindLabel: '配置',
        tone: 'amber',
        title: c.dataId,
        subtitle: `命名空间 ${c.namespaceId} · ${c.groupName}${c.encrypted ? ' · PQC加密' : ''}`,
        meta: `v${c.revision}`,
        searchHay: `${c.dataId} ${c.namespaceId} ${c.groupName} ${c.description || ''}`.toLowerCase(),
        target: { tab: 'configs', namespaceId: c.namespaceId, keyword: c.dataId },
      })
    }
    catalog.value = items
  } finally {
    loading.value = false
  }
}

function move(step: number) {
  const len = filtered.value.length
  if (!len) return
  cursor.value = (cursor.value + step + len) % len
}

function chooseCurrent() {
  const item = filtered.value[cursor.value]
  if (item) selectItem(item)
}

function selectItem(item: CmdItem) {
  emit('update:modelValue', false)
  emit('jump', item.target)
}
</script>

<style lang="scss">
.cmd-dialog {
  .el-dialog__header { display: none; }
  .el-dialog__body { padding: 0 !important; }
}
</style>

<style scoped lang="scss">
.cmd-search-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 18px;
  border-bottom: 1px solid var(--reg-line);
}
.cmd-search-icon {
  font-size: 18px;
  color: var(--reg-ink-mute);
}
.cmd-input {
  flex: 1;
  border: 0;
  outline: none;
  font-size: 15px;
  color: var(--reg-ink);
  background: transparent;
  font-family: var(--reg-font-sans);
  &::placeholder { color: #94a3b8; }
}
.cmd-kbd {
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 5px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
  color: var(--reg-ink-mute);
}
.cmd-loading,
.cmd-empty {
  padding: 36px 20px;
  text-align: center;
  font-size: 13px;
  color: var(--reg-ink-mute);
}
.cmd-list {
  max-height: 390px;
  overflow-y: auto;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.cmd-item {
  width: 100%;
  border: 0;
  border-radius: 10px;
  background: transparent;
  padding: 10px 12px;
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
  text-align: left;
  transition: background-color 110ms ease-out;
  &.active {
    background: var(--reg-brand-wash);
  }
}
.cmd-badge {
  flex-shrink: 0;
  font-size: 11px;
  font-weight: 700;
  padding: 3px 8px;
  border-radius: 6px;
  &.blue { background: var(--reg-blue-bg); color: var(--reg-blue-fg); }
  &.green { background: var(--reg-green-bg); color: var(--reg-green-fg); }
  &.cyan { background: var(--reg-cyan-bg); color: var(--reg-cyan-fg); }
  &.amber { background: var(--reg-amber-bg); color: var(--reg-amber-fg); }
  &.violet { background: var(--reg-violet-bg); color: var(--reg-violet-fg); }
}
.cmd-main {
  flex: 1;
  min-width: 0;
  .cmd-title {
    font-size: 13.5px;
    font-weight: 700;
    color: var(--reg-ink);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .cmd-sub {
    font-size: 12px;
    color: var(--reg-ink-mute);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    margin-top: 2px;
  }
}
.cmd-meta {
  flex-shrink: 0;
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.cmd-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 16px;
  border-top: 1px solid var(--reg-line);
  background: #f8fafd;
  font-size: 12px;
  color: var(--reg-ink-mute);
  .cmd-kbd { margin-right: 4px; }
}
</style>
