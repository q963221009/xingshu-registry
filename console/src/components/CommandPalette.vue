<template>
  <el-dialog
    :model-value="modelValue"
    width="620px"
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
        placeholder="搜索服务、配置、前端应用、AI 资产或特性开关..."
        @keydown.down.prevent="move(1)"
        @keydown.up.prevent="move(-1)"
        @keydown.enter.prevent="chooseCurrent"
      />
      <kbd class="cmd-kbd mono">ESC</kbd>
    </div>

    <div v-if="loading && !filtered.length" class="cmd-loading">正在检索...</div>
    <div v-else-if="!filtered.length" class="cmd-empty">
      未找到与 “{{ query }}” 匹配的资产或导航项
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
      <span class="mono" style="margin-left: auto">命中 {{ filtered.length }} 项</span>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Search } from '@element-plus/icons-vue'
import { registryApi, type UnifiedSearchHit } from '../api/registry'

export type NavTab = 'overview' | 'services' | 'configs' | 'apps' | 'topology' | 'security'

export interface CommandTarget {
  tab: NavTab
  namespaceId?: string
  keyword?: string
  openService?: string
  subTab?: string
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
const remoteItems = ref<CmdItem[]>([])
let debounceTimer: ReturnType<typeof setTimeout> | null = null
let seqToken = 0

const PLANE_META: Record<string, { label: string; tone: CmdItem['tone'] }> = {
  SERVICE: { label: '服务', tone: 'green' },
  FRONTEND: { label: '前端', tone: 'cyan' },
  AI_ASSET: { label: 'AI 资产', tone: 'violet' },
  CONFIG: { label: '配置', tone: 'amber' },
  FLAG: { label: '开关', tone: 'blue' },
  TRAFFIC: { label: '泳道路由', tone: 'blue' },
}

const navItems = computed<CmdItem[]>(() => {
  const base: CmdItem[] = [
    { uid: 'nav-ov', kindLabel: '导航', tone: 'blue', title: '总览', subtitle: '集群状态、异常提醒与命名空间', meta: 'Overview', searchHay: '总览 overview 集群 命名空间', target: { tab: 'overview' } },
    { uid: 'nav-svc', kindLabel: '导航', tone: 'green', title: '服务', subtitle: '后端微服务实例治理与泳道路由', meta: 'Services', searchHay: '服务 services 实例 摘流 权重 泳道', target: { tab: 'services' } },
    { uid: 'nav-cfg', kindLabel: '导航', tone: 'amber', title: '配置', subtitle: '动态配置、特性开关与跨环境对比', meta: 'Configs', searchHay: '配置 configs 灰度 diff 开关 对比', target: { tab: 'configs' } },
    { uid: 'nav-apps', kindLabel: '导航', tone: 'cyan', title: '应用与 AI', subtitle: '前端微应用探活与 AI/MCP 资产目录', meta: 'Apps & AI', searchHay: '应用 ai mcp 前端 微应用 apps', target: { tab: 'apps' } },
    { uid: 'nav-topo', kindLabel: '导航', tone: 'cyan', title: '拓扑', subtitle: '实时调用链与爆炸半径推演', meta: 'Topology', searchHay: '拓扑 topology 调用链 爆炸半径', target: { tab: 'topology' } },
  ]
  if (props.canWrite) {
    base.push({ uid: 'nav-sec', kindLabel: '导航', tone: 'violet', title: '安全', subtitle: '账号权限、应用集成与审计日志', meta: 'Security', searchHay: '安全 security 用户 审计 集成', target: { tab: 'security' } })
  }
  return base
})

const filtered = computed(() => {
  const q = query.value.trim().toLowerCase()
  const matchedNav = q
    ? navItems.value.filter(it => it.searchHay.toLowerCase().includes(q) || it.title.toLowerCase().includes(q))
    : navItems.value
  return [...matchedNav, ...remoteItems.value].slice(0, 30)
})

watch(query, (val) => {
  cursor.value = 0
  if (debounceTimer) clearTimeout(debounceTimer)
  const trimmed = val.trim()
  if (!trimmed) {
    remoteItems.value = []
    return
  }
  debounceTimer = setTimeout(() => runSearch(trimmed), 160)
})

async function runSearch(q: string) {
  const token = ++seqToken
  loading.value = true
  try {
    const hits: UnifiedSearchHit[] = await registryApi.unifiedSearch(q, '', 24)
    if (token !== seqToken) return
    remoteItems.value = hits.map((h, i) => {
      const meta = PLANE_META[h.plane] || { label: h.plane, tone: 'blue' as const }
      const tab = (['overview', 'services', 'configs', 'apps', 'topology', 'security'].includes(h.targetTab)
        ? h.targetTab
        : 'services') as NavTab
      const target: CommandTarget = {
        tab,
        namespaceId: h.namespaceId || undefined,
        keyword: h.key || h.title,
      }
      if (h.plane === 'SERVICE' || h.plane === 'TRAFFIC') {
        target.openService = h.key
      } else if (h.plane === 'AI_ASSET') {
        target.subTab = 'ai'
      } else if (h.plane === 'FRONTEND') {
        target.subTab = 'frontend'
      } else if (h.plane === 'FLAG') {
        target.subTab = 'flags'
      }
      return {
        uid: `${h.plane}-${h.namespaceId}-${h.key}-${i}`,
        kindLabel: meta.label,
        tone: meta.tone,
        title: h.title,
        subtitle: h.subtitle,
        meta: h.badge || h.namespaceId,
        searchHay: `${h.title} ${h.subtitle} ${h.key}`,
        target,
      }
    })
  } catch {
    if (token === seqToken) remoteItems.value = []
  } finally {
    if (token === seqToken) loading.value = false
  }
}

function onOpened() {
  query.value = ''
  remoteItems.value = []
  cursor.value = 0
  nextTick(() => inputRef.value?.focus())
}

function move(delta: number) {
  const len = filtered.value.length
  if (!len) return
  cursor.value = (cursor.value + delta + len) % len
}

function chooseCurrent() {
  const it = filtered.value[cursor.value]
  if (it) selectItem(it)
}

function selectItem(it: CmdItem) {
  emit('update:modelValue', false)
  emit('jump', it.target)
}

onBeforeUnmount(() => {
  if (debounceTimer) clearTimeout(debounceTimer)
})
</script>

<style scoped lang="scss">
.cmd-search-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 4px 12px;
  border-bottom: 1px solid var(--reg-line);
}
.cmd-search-icon {
  font-size: 17px;
  color: var(--reg-ink-mute);
}
.cmd-input {
  flex: 1;
  border: none;
  outline: none;
  font-size: 15px;
  background: transparent;
  color: var(--reg-ink);
}
.cmd-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 360px;
  overflow-y: auto;
  padding: 10px 0;
}
.cmd-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 9px 10px;
  border: none;
  border-radius: 10px;
  background: transparent;
  cursor: pointer;
  text-align: left;
  &.active, &:hover {
    background: var(--reg-brand-wash);
  }
}
.cmd-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 58px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 700;
  &.blue { background: var(--reg-blue-bg); color: var(--reg-blue-fg); }
  &.green { background: var(--reg-green-bg); color: var(--reg-green-fg); }
  &.cyan { background: var(--reg-cyan-bg); color: var(--reg-cyan-fg); }
  &.amber { background: var(--reg-amber-bg); color: var(--reg-amber-fg); }
  &.violet { background: var(--reg-violet-bg); color: var(--reg-violet-fg); }
}
.cmd-main {
  flex: 1;
  min-width: 0;
}
.cmd-title {
  font-size: 13.5px;
  font-weight: 600;
  color: var(--reg-ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.cmd-sub {
  font-size: 12px;
  color: var(--reg-ink-mute);
}
.cmd-meta {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.cmd-loading, .cmd-empty {
  padding: 28px 0;
  text-align: center;
  font-size: 13px;
  color: var(--reg-ink-mute);
}
.cmd-foot {
  display: flex;
  align-items: center;
  gap: 14px;
  padding-top: 10px;
  border-top: 1px solid var(--reg-line);
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.cmd-kbd {
  display: inline-block;
  padding: 1px 6px;
  margin-right: 4px;
  border-radius: 5px;
  border: 1px solid var(--reg-line-ctl);
  background: var(--reg-sunken);
  font-size: 11px;
}
</style>
