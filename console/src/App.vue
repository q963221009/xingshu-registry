<template>
  <div v-if="ssoPending" class="sso-boot-veil">
    <div class="sso-card">
      <div class="sso-spinner" />
      <div class="sso-title">正在通过应用集成安全鉴权...</div>
      <div class="sso-sub mono">NIST ML-KEM-768 + ML-DSA-65 抗量子双向隧道握手与免密票据核验中</div>
      <div v-if="ssoError" class="sso-err">
        <span>{{ ssoError }}</span>
        <el-button size="small" type="primary" @click="requestParentSso">重新签发集成票据</el-button>
      </div>
    </div>
  </div>
  <LoginView v-else-if="!authed" @authenticated="onAuthenticated" />
  <div v-else class="starhub-app" :class="[{ collapsed: sidebarCollapsed, embedded: isEmbedded }, `density-${density}`]">
    <!-- 左侧 6 项极简扁平菜单 -->
    <aside class="app-sidebar">
      <div class="sidebar-brand" @click="switchTab('overview')">
        <div class="brand-logo" aria-hidden="true">
          <svg viewBox="0 0 36 36" fill="none">
            <rect x="2" y="2" width="32" height="32" rx="10" fill="url(#sideMark)" />
            <circle cx="18" cy="18" r="9.5" stroke="rgba(255,255,255,0.28)" stroke-width="1.2" stroke-dasharray="3 3" />
            <circle cx="18" cy="10.5" r="2.6" fill="#2dd4bf" />
            <circle cx="11.5" cy="22.5" r="2.4" fill="#93c5fd" />
            <circle cx="24.5" cy="22.5" r="2.4" fill="#c4b5fd" />
            <circle cx="18" cy="18" r="3" fill="#ffffff" />
            <defs>
              <linearGradient id="sideMark" x1="2" y1="2" x2="34" y2="34">
                <stop stop-color="#2b45c5" />
                <stop offset="1" stop-color="#0f766e" />
              </linearGradient>
            </defs>
          </svg>
        </div>
        <div v-if="!sidebarCollapsed" class="brand-meta">
          <div class="brand-cn">星枢 · XingShu</div>
          <div class="brand-sub">服务注册与配置中心</div>
        </div>
      </div>

      <nav class="sidebar-nav">
        <button
          v-for="tab in navTabs"
          :key="tab.key"
          class="side-item"
          :class="{ active: activeTab === tab.key }"
          :title="tab.label"
          @click="switchTab(tab.key)"
        >
          <span class="side-icon" :class="tab.tone">
            <el-icon><component :is="tab.icon" /></el-icon>
          </span>
          <span v-if="!sidebarCollapsed" class="side-text">{{ tab.label }}</span>
          <span v-if="!sidebarCollapsed && tab.badge !== undefined" class="side-badge mono">{{ tab.badge }}</span>
        </button>
      </nav>

      <div class="sidebar-foot">
        <div v-if="!sidebarCollapsed" class="cluster-mini">
          <div class="mini-row">
            <span class="reg-pill ok" style="height: 22px; font-size: 11px">
              <i class="dot pulse" />{{ overview?.clusterMode === 'STANDALONE' ? '单节点运行' : `${overview?.clusterNodeCount ?? 1} 节点在线` }}
            </span>
            <span class="mono mini-port">:{{ overview?.grpcPort ?? 9009 }}</span>
          </div>
          <div class="mini-sec mono" :title="viaGatewayAppId ? `经业务网关双向授权 · ${viaGatewayAppId}` : '全站采用 NIST ML-KEM-768 + ML-DSA-65 + AES-256-GCM 双向抗量子隧道'">
            <el-icon size="12"><Lock /></el-icon>
            {{ viaGatewayAppId ? `双向网关 · ${viaGatewayAppId}` : (overview?.pqcMode === 'STRICT_PQC_ONLY' ? '抗量子单轨' : '后量子隧道') }}
          </div>
        </div>
        <el-tooltip v-else :content="`${overview?.clusterNodeCount ?? 1} 节点在线 · gRPC :${overview?.grpcPort ?? 9009}`" placement="right">
          <div class="mini-dot-only"><span class="dot-green" /></div>
        </el-tooltip>
      </div>
    </aside>

    <!-- 右侧主工作区 -->
    <div class="app-stage">
      <header class="stage-topbar">
        <div class="topbar-left">
          <el-button class="collapse-btn" size="small" text @click="sidebarCollapsed = !sidebarCollapsed">
            <el-icon size="18"><Expand v-if="sidebarCollapsed" /><Fold v-else /></el-icon>
          </el-button>
          <h1>{{ currentTitle }}</h1>
        </div>

        <div class="topbar-right">
          <div class="ns-global-box" title="全局命名空间：自动同步到全部页面">
            <span class="ns-lbl">空间</span>
            <el-select v-model="globalNs" size="small" style="width: 132px" class="ns-select">
              <el-option label="全部空间" value="" />
              <el-option
                v-for="item in namespaces"
                :key="item.namespaceId"
                :label="item.namespaceName"
                :value="item.namespaceId"
              />
            </el-select>
          </div>

          <button class="cmd-trigger" @click="sdkGuideOpen = true" title="SDK 与协议接入指南">
            <el-icon><Document /></el-icon>
            <span class="cmd-placeholder">接入指南</span>
          </button>

          <button class="cmd-trigger" @click="cmdOpen = true" title="全局搜索 (Ctrl+K)">
            <el-icon><Search /></el-icon>
            <span class="cmd-placeholder">搜索服务 / 配置...</span>
            <kbd class="cmd-key mono">Ctrl K</kbd>
          </button>

          <el-tooltip content="刷新当前数据" placement="bottom">
            <el-button size="small" class="icon-btn" :loading="refreshing" @click="refreshAll">
              <el-icon v-if="!refreshing"><Refresh /></el-icon>
            </el-button>
          </el-tooltip>

          <el-dropdown trigger="click" @command="onUserCommand">
            <button class="user-chip">
              <span class="avatar">{{ (profile?.displayName || profile?.username || '管').slice(0, 1).toUpperCase() }}</span>
              <span class="u-info">
                <span class="u-name">{{ profile?.displayName || profile?.username }}</span>
                <span class="u-role">{{ roleLabel }}</span>
              </span>
              <el-icon style="color: var(--reg-ink-mute)"><ArrowDown /></el-icon>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled style="font-size: 11px; color: #94a3b8">列表密度</el-dropdown-item>
                <el-dropdown-item command="density:compact">{{ density === 'compact' ? '✓ ' : '' }}紧凑模式</el-dropdown-item>
                <el-dropdown-item command="density:default">{{ density === 'default' ? '✓ ' : '' }}标准模式</el-dropdown-item>
                <el-dropdown-item command="density:comfortable">{{ density === 'comfortable' ? '✓ ' : '' }}舒适模式</el-dropdown-item>
                <el-dropdown-item divided disabled style="font-size: 11px; color: #94a3b8">自动刷新</el-dropdown-item>
                <el-dropdown-item command="poll:0">{{ pollSec === 0 ? '✓ ' : '' }}暂停</el-dropdown-item>
                <el-dropdown-item command="poll:10">{{ pollSec === 10 ? '✓ ' : '' }}每 10 秒</el-dropdown-item>
                <el-dropdown-item command="poll:30">{{ pollSec === 30 ? '✓ ' : '' }}每 30 秒</el-dropdown-item>
                <template v-if="!isEmbedded">
                  <el-dropdown-item v-if="profile?.authSource !== 'APP_INTEGRATION'" divided command="pwd">修改密码</el-dropdown-item>
                  <el-dropdown-item command="logout" :divided="profile?.authSource === 'APP_INTEGRATION'">退出登录</el-dropdown-item>
                </template>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>

      <main class="stage-body">
        <Transition name="tab-stage" mode="out-in">
          <OverviewTab
            v-if="activeTab === 'overview'"
            key="overview"
            :data="overview"
            :namespaces="namespaces"
            :can-write="canWrite"
            :refresh-tick="refreshTick"
            @refresh="refreshAll"
            @navigate="onOverviewNavigate"
          />
          <ServicesTab
            v-else-if="activeTab === 'services'"
            key="services"
            :global-ns="globalNs"
            :initial-keyword="jumpKeyword"
            :initial-filter="servicesFilter"
            :refresh-tick="refreshTick"
            @open-service="openServiceDrawer"
          />
          <ConfigsTab
            v-else-if="activeTab === 'configs'"
            key="configs"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :initial-keyword="jumpKeyword"
            :initial-sub-tab="configsSubTab"
            :initial-open-config="pendingOpenConfig"
            :can-write="canWrite"
            :refresh-tick="refreshTick"
            @open-service="openServiceDrawer"
            @consumed-open-config="pendingOpenConfig = null"
          />
          <AppsAiTab
            v-else-if="activeTab === 'apps'"
            key="apps"
            :global-ns="globalNs"
            :initial-sub-tab="appsSubTab"
            :initial-keyword="jumpKeyword"
            :can-write="canWrite"
            :refresh-tick="refreshTick"
            @open-service="openServiceDrawer"
          />
          <TopologyRadarTab
            v-else-if="activeTab === 'topology'"
            key="topology"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :can-write="canWrite"
            @open-service="openServiceDrawer"
          />
          <UsersSecurityTab
            v-else
            key="security"
            :namespaces="namespaces"
            :is-super-admin="isSuperAdmin"
            :current-username="profile?.username || ''"
          />
        </Transition>
      </main>
    </div>

    <!-- 统一右侧对象上下文抽屉 -->
    <ServiceContextDrawer
      v-model="ctxDrawerOpen"
      :service-name="ctxServiceName"
      :namespace-id="ctxNamespaceId"
      :group-name="ctxGroupName"
      :can-write="canWrite"
      @open-config="onOpenConfigFromDrawer"
      @open-flags="onOpenFlagsFromDrawer"
      @switch-service="(p) => { ctxServiceName = p.serviceName; ctxNamespaceId = p.namespaceId }"
      @updated="onDrawerUpdated"
    />

    <!-- 全局 Ctrl+K 命令面板 -->
    <CommandPalette v-model="cmdOpen" :can-write="canWrite" @jump="onCommandJump" />

    <!-- 交互式 SDK 与协议接入指南抽屉 -->
    <SdkGuideDrawer
      v-model="sdkGuideOpen"
      :namespace-id="globalNs || 'prod'"
      :grpc-port="overview?.grpcPort ?? 9009"
    />

    <!-- 修改密码弹窗 -->
    <el-dialog
      v-model="pwdVisible"
      :title="forcedPwdReset ? '安全策略要求：首次登录必须修改初始密码' : '修改个人登录密码'"
      width="440px"
      align-center
      append-to-body
      destroy-on-close
      :close-on-click-modal="!forcedPwdReset"
      :close-on-press-escape="!forcedPwdReset"
      :show-close="!forcedPwdReset"
      class="dwl-center-dialog"
    >
      <el-alert
        v-if="forcedPwdReset"
        type="warning"
        :closable="false"
        show-icon
        title="未完成密码修改前，服务端已强制拦截全部业务操作接口。"
        style="margin-bottom: 14px"
      />
      <el-form :model="pwdForm" label-position="top">
        <el-form-item label="当前原密码">
          <el-input v-model="pwdForm.oldPassword" type="password" show-password placeholder="请输入当前密码" />
        </el-form-item>
        <el-form-item label="新密码（至少 8 位，含大写、小写、数字、符号中至少 3 类）">
          <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="请输入新密码" />
        </el-form-item>
        <el-form-item label="确认新密码">
          <el-input v-model="pwdForm.confirmPassword" type="password" show-password placeholder="请再次输入新密码" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button v-if="!forcedPwdReset" @click="pwdVisible = false">取消</el-button>
        <el-button v-else @click="logout">退出登录</el-button>
        <el-button type="primary" :loading="savingPwd" @click="submitChangePwd">确认修改并刷新会话</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import {
  ArrowDown, Cpu, Document, Expand, Fold, Grid, Lock, Odometer, Refresh, Search, Share,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  clearSession,
  getToken,
  registryApi,
  setPwdResetRequiredHandler,
  setSession,
  setUnauthorizedHandler,
  type NamespaceItem,
  type OverviewMetrics,
  type UserSessionProfile,
} from './api/registry'
import { setGatewayBridge } from './api/pqcTransport'
import LoginView from './components/LoginView.vue'
import OverviewTab from './components/OverviewTab.vue'
import ServicesTab from './components/ServicesTab.vue'
import ConfigsTab from './components/ConfigsTab.vue'
import AppsAiTab from './components/AppsAiTab.vue'
import TopologyRadarTab from './components/TopologyRadarTab.vue'
import UsersSecurityTab from './components/UsersSecurityTab.vue'
import ServiceContextDrawer from './components/ServiceContextDrawer.vue'
import CommandPalette, { type CommandTarget, type NavTab } from './components/CommandPalette.vue'
import SdkGuideDrawer from './components/SdkGuideDrawer.vue'

type Density = 'compact' | 'default' | 'comfortable'

const isEmbedded = ref(
  new URLSearchParams(window.location.search).get('embed') === '1' || window.self !== window.top
)
const ssoPending = ref(false)
const ssoError = ref('')
const viaGatewayAppId = ref('')

const authed = ref(Boolean(getToken()))
const profile = ref<UserSessionProfile | null>(null)
const activeTab = ref<NavTab>('overview')
const sidebarCollapsed = ref(isEmbedded.value)
const overview = ref<OverviewMetrics | null>(null)
const namespaces = ref<NamespaceItem[]>([])
const refreshing = ref(false)
const refreshTick = ref(0)

const globalNs = ref('')
const jumpKeyword = ref('')
const servicesFilter = ref('ALL')
const configsSubTab = ref('configs')
const appsSubTab = ref('frontend')
const pendingOpenConfig = ref<{ namespaceId: string; groupName: string; dataId: string; isNew?: boolean } | null>(null)

// 统一对象上下文抽屉
const ctxDrawerOpen = ref(false)
const ctxServiceName = ref('')
const ctxNamespaceId = ref('prod')
const ctxGroupName = ref('DEFAULT_GROUP')

const cmdOpen = ref(false)
const sdkGuideOpen = ref(false)
const density = ref<Density>((localStorage.getItem('dwl_reg_density') as Density) || 'default')
const pollSec = ref<number>(Number(localStorage.getItem('dwl_reg_poll_sec') || '10'))

const pwdVisible = ref(false)
const forcedPwdReset = ref(false)
const savingPwd = ref(false)
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const isSuperAdmin = computed(() => profile.value?.roleCode === 'SUPER_ADMIN')
const canWrite = computed(() => profile.value?.roleCode === 'SUPER_ADMIN' || profile.value?.roleCode === 'OPERATOR')
const roleLabel = computed(() => {
  const r = profile.value?.roleCode
  return r === 'SUPER_ADMIN' ? '超级管理员' : r === 'OPERATOR' ? '运维操作员' : '只读观察者'
})

const navTabs = computed(() => {
  const list: Array<{ key: NavTab; label: string; icon: any; tone: string; badge?: number }> = [
    { key: 'overview', label: '总览', icon: Odometer, tone: 'blue' },
    { key: 'services', label: '服务', icon: Cpu, tone: 'green', badge: overview.value?.serviceCount },
    { key: 'configs', label: '配置', icon: Document, tone: 'amber', badge: overview.value?.configCount },
    {
      key: 'apps',
      label: '应用与 AI',
      icon: Grid,
      tone: 'cyan',
      badge: (overview.value?.frontendAppCount || 0) + (overview.value?.aiAssetCount || 0),
    },
    { key: 'topology', label: '拓扑', icon: Share, tone: 'violet' },
  ]
  if (canWrite.value) {
    list.push({ key: 'security', label: '安全', icon: Lock, tone: 'violet' })
  }
  return list
})

const titleMap: Record<NavTab, string> = {
  overview: '总览',
  services: '服务',
  configs: '配置',
  apps: '应用与 AI',
  topology: '拓扑',
  security: '安全',
}
const currentTitle = computed(() => titleMap[activeTab.value])

let timer: number | undefined
let ssoFallbackTimer: number | undefined

function switchTab(tab: NavTab) {
  jumpKeyword.value = ''
  if (tab === 'services') servicesFilter.value = 'ALL'
  activeTab.value = tab
}

function openServiceDrawer(payload: { serviceName: string; namespaceId: string; groupName?: string }) {
  ctxServiceName.value = payload.serviceName
  ctxNamespaceId.value = payload.namespaceId || globalNs.value || 'prod'
  ctxGroupName.value = payload.groupName || 'DEFAULT_GROUP'
  ctxDrawerOpen.value = true
}

function onOpenConfigFromDrawer(payload: { namespaceId: string; groupName: string; dataId: string; isNew?: boolean }) {
  configsSubTab.value = 'configs'
  activeTab.value = 'configs'
  pendingOpenConfig.value = payload
}

function onOpenFlagsFromDrawer() {
  configsSubTab.value = 'flags'
  activeTab.value = 'configs'
  ctxDrawerOpen.value = false
}

function onDrawerUpdated() {
  refreshTick.value++
  refreshMeta()
}

function onOverviewNavigate(payload: {
  tab: NavTab
  namespaceId?: string
  filter?: string
  subTab?: string
  createConfig?: boolean
}) {
  if (payload.namespaceId !== undefined) globalNs.value = payload.namespaceId
  if (payload.tab === 'services') servicesFilter.value = payload.filter || 'ALL'
  if (payload.tab === 'configs') {
    configsSubTab.value = payload.subTab || 'configs'
    if (payload.createConfig) {
      pendingOpenConfig.value = {
        namespaceId: payload.namespaceId || globalNs.value || 'prod',
        groupName: 'DEFAULT_GROUP',
        dataId: '',
        isNew: true,
      }
    }
  }
  if (payload.tab === 'apps' && payload.subTab) {
    appsSubTab.value = payload.subTab
  }
  activeTab.value = payload.tab
}

function onCommandJump(target: CommandTarget) {
  if (target.namespaceId !== undefined) globalNs.value = target.namespaceId
  if (target.subTab) {
    if (target.tab === 'apps') appsSubTab.value = target.subTab
    if (target.tab === 'configs') configsSubTab.value = target.subTab
  }
  jumpKeyword.value = target.keyword || ''
  activeTab.value = target.tab
  if (target.openService) {
    openServiceDrawer({ serviceName: target.openService, namespaceId: target.namespaceId || globalNs.value || 'prod' })
  }
}

function onUserCommand(cmd: string) {
  if (cmd.startsWith('density:')) {
    const val = cmd.slice(8) as Density
    density.value = val
    localStorage.setItem('dwl_reg_density', val)
    return
  }
  if (cmd.startsWith('poll:')) {
    const sec = Number(cmd.slice(5))
    pollSec.value = sec
    localStorage.setItem('dwl_reg_poll_sec', String(sec))
    startPolling()
    ElMessage.success(sec === 0 ? '已暂停自动刷新' : `已切换为每 ${sec} 秒自动刷新`)
    return
  }
  if (cmd === 'pwd') openChangePwd(false)
  if (cmd === 'logout') logout()
}

function onGlobalKeydown(e: KeyboardEvent) {
  if (!authed.value || forcedPwdReset.value) return
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    cmdOpen.value = !cmdOpen.value
  }
}

async function refreshMeta() {
  if (!authed.value || forcedPwdReset.value) return
  refreshing.value = true
  try {
    const [ov, nss] = await Promise.all([registryApi.overview(), registryApi.listNamespaces()])
    overview.value = ov
    namespaces.value = nss
  } catch {
  } finally {
    refreshing.value = false
  }
}

function refreshAll() {
  refreshTick.value++
  refreshMeta()
}

function startPolling() {
  stopPolling()
  if (pollSec.value > 0) {
    timer = window.setInterval(refreshMeta, pollSec.value * 1000)
  }
}

function stopPolling() {
  if (timer) {
    window.clearInterval(timer)
    timer = undefined
  }
}

function openChangePwd(forced: boolean) {
  forcedPwdReset.value = forced
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirmPassword = ''
  pwdVisible.value = true
}

async function submitChangePwd() {
  if (!pwdForm.oldPassword || !pwdForm.newPassword) {
    ElMessage.warning('请填写原密码与新密码')
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    ElMessage.warning('两次输入的新密码不一致')
    return
  }
  savingPwd.value = true
  try {
    const res = await registryApi.changePassword(pwdForm.oldPassword, pwdForm.newPassword)
    setSession(res.token, profile.value?.username || '')
    forcedPwdReset.value = false
    if (profile.value) profile.value.pwdResetRequired = false
    pwdVisible.value = false
    ElMessage.success('密码修改成功，会话已安全刷新')
    await refreshMeta()
    startPolling()
  } catch (e: any) {
    ElMessage.error(e?.message || '修改密码失败')
  } finally {
    savingPwd.value = false
  }
}

function onAuthenticated(p: UserSessionProfile) {
  profile.value = p
  authed.value = true
  if (p.pwdResetRequired) {
    openChangePwd(true)
    return
  }
  refreshMeta()
  startPolling()
}

async function logout() {
  stopPolling()
  try {
    if (getToken()) await registryApi.logout()
  } catch {}
  clearSession()
  authed.value = false
  profile.value = null
  forcedPwdReset.value = false
  pwdVisible.value = false
}

function isTrustedParentOrigin(origin: string): boolean {
  if (!origin) return false
  if (origin === window.location.origin) return true
  const extra = String((import.meta as any).env?.VITE_TRUSTED_PARENT_ORIGINS || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  if (extra.includes(origin)) return true
  if (/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/i.test(origin)) return true
  return false
}

function readHashTicket(): string {
  const hash = window.location.hash || ''
  const m = hash.match(/sso_ticket=([^&]+)/)
  if (!m) return ''
  const ticket = decodeURIComponent(m[1])
  window.history.replaceState(null, '', window.location.pathname + window.location.search)
  return ticket
}

function readQueryTicket(): string {
  const sp = new URLSearchParams(window.location.search)
  const ticket = sp.get('ticket') || sp.get('sso_ticket') || ''
  if (!ticket) return ''
  sp.delete('ticket')
  sp.delete('sso_ticket')
  const qs = sp.toString()
  window.history.replaceState(null, '', window.location.pathname + (qs ? `?${qs}` : '') + window.location.hash)
  return ticket
}

async function exchangeSsoTicket(ticket: string) {
  if (!ticket) return
  ssoPending.value = true
  ssoError.value = ''
  try {
    const res = await registryApi.integrationLoginByTicket(ticket)
    setSession(res.token, res.username)
    ssoPending.value = false
    onAuthenticated(res)
  } catch (e: any) {
    ssoError.value = e?.message || '应用集成票据核验失败'
    if (!isEmbedded.value) {
      ssoPending.value = false
      ElMessage.error(ssoError.value)
    }
  }
}

function clearSsoFallbackTimer() {
  if (ssoFallbackTimer) {
    window.clearTimeout(ssoFallbackTimer)
    ssoFallbackTimer = undefined
  }
}

function requestParentSso() {
  ssoError.value = ''
  ssoPending.value = true
  try {
    window.parent?.postMessage({ type: 'dwl-registry-need-sso' }, '*')
  } catch {
    ssoError.value = '无法与宿主窗口建立通信，请检查浏览器嵌入策略'
  }
}

function mapNavigateTab(rawTab: string): NavTab {
  if (rawTab === 'frontend' || rawTab === 'aiMesh') {
    appsSubTab.value = rawTab === 'aiMesh' ? 'ai' : 'frontend'
    return 'apps'
  }
  const validTabs: NavTab[] = ['overview', 'services', 'configs', 'apps', 'topology', 'security']
  return validTabs.includes(rawTab as NavTab) ? (rawTab as NavTab) : 'overview'
}

async function handleSsoMessage(event: MessageEvent) {
  if (!isTrustedParentOrigin(event.origin)) return
  const msg = event.data
  if (!msg || typeof msg !== 'object') return
  if (
    (msg.type === 'dwl-registry-sso' || msg.type === 'dwl-registry-sso-ticket') &&
    typeof msg.ticket === 'string' &&
    msg.ticket.trim()
  ) {
    clearSsoFallbackTimer()
    const apiBase = String(msg.gatewayApiBase || '').trim()
    const appId = String(msg.gatewayAppId || '').trim()
    const appKey = String(msg.gatewayAppKey || '').trim()
    if (isEmbedded.value && msg.bidirectionalEnabled && apiBase && appId && appKey) {
      setGatewayBridge({ apiBase, appId, appKey })
      viaGatewayAppId.value = appId
    } else {
      setGatewayBridge(null)
      viaGatewayAppId.value = ''
    }
    await exchangeSsoTicket(msg.ticket.trim())
    return
  }
  if (msg.type === 'dwl-registry-navigate' && typeof msg.tab === 'string') {
    activeTab.value = mapNavigateTab(msg.tab)
  }
}

onMounted(async () => {
  setUnauthorizedHandler(() => {
    stopPolling()
    authed.value = false
    profile.value = null
    if (isEmbedded.value) {
      requestParentSso()
    }
  })
  setPwdResetRequiredHandler(() => {
    if (authed.value) openChangePwd(true)
  })
  window.addEventListener('keydown', onGlobalKeydown)
  window.addEventListener('message', handleSsoMessage)

  const initialTicket = readHashTicket() || readQueryTicket()
  if (initialTicket) {
    await exchangeSsoTicket(initialTicket)
    return
  }

  if (isEmbedded.value) {
    ssoPending.value = true
    try {
      window.parent?.postMessage({ type: 'dwl-registry-ready' }, '*')
    } catch {}
    ssoFallbackTimer = window.setTimeout(async () => {
      if (!ssoPending.value || ssoError.value) return
      if (getToken()) {
        try {
          const me = await registryApi.me()
          ssoPending.value = false
          onAuthenticated(me)
          return
        } catch {
          clearSession()
          authed.value = false
        }
      }
      requestParentSso()
    }, 2200)
    return
  }

  if (getToken()) {
    try {
      const me = await registryApi.me()
      onAuthenticated(me)
    } catch {
      clearSession()
      authed.value = false
    }
  }
})

onBeforeUnmount(() => {
  stopPolling()
  clearSsoFallbackTimer()
  window.removeEventListener('keydown', onGlobalKeydown)
  window.removeEventListener('message', handleSsoMessage)
})
</script>

<style scoped lang="scss">
.starhub-app {
  display: flex;
  min-height: 100vh;
  width: 100%;
  background: var(--reg-canvas);
}

.app-sidebar {
  width: 212px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  padding: 14px 12px;
  background: var(--reg-surface);
  border-right: 1px solid var(--reg-line);
  position: sticky;
  top: 0;
  height: 100vh;
  transition: width 180ms ease;
}

.starhub-app.collapsed .app-sidebar {
  width: 68px;
  align-items: center;
  padding: 14px 8px;
}

.sidebar-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 6px 18px;
  cursor: pointer;
}

.brand-logo {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  svg { width: 100%; height: 100%; }
}

.brand-cn {
  font-size: 14.5px;
  font-weight: 800;
  color: var(--reg-ink);
  letter-spacing: -0.01em;
}
.brand-sub {
  font-size: 11px;
  color: var(--reg-ink-mute);
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
}

.side-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 40px;
  padding: 0 10px;
  border: none;
  border-radius: 10px;
  background: transparent;
  color: var(--reg-ink-body);
  font-size: 13.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background 140ms ease, color 140ms ease;
  &:hover {
    background: var(--reg-sunken);
    color: var(--reg-ink);
  }
  &.active {
    background: var(--reg-brand-wash);
    color: var(--reg-brand-deep);
  }
}

.starhub-app.collapsed .side-item {
  justify-content: center;
  padding: 0;
  width: 42px;
}

.side-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  font-size: 16px;
}

.side-text {
  flex: 1;
  text-align: left;
}

.side-badge {
  font-size: 11px;
  font-weight: 700;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--reg-sunken);
  color: var(--reg-ink-mute);
}
.side-item.active .side-badge {
  background: rgba(43, 69, 197, 0.14);
  color: var(--reg-brand-deep);
}

.sidebar-foot {
  padding-top: 12px;
  border-top: 1px solid var(--reg-line);
}
.cluster-mini {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.mini-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.mini-port {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.mini-sec {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 11.5px;
  color: var(--reg-ink-mute);
  padding-left: 4px;
}
.mini-dot-only {
  display: flex;
  justify-content: center;
  padding: 4px 0;
}
.dot-green {
  width: 10px;
  height: 10px;
  border-radius: 999px;
  background: #16a34a;
}

.app-stage {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.stage-topbar {
  height: 58px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 22px;
  background: var(--reg-surface);
  border-bottom: 1px solid var(--reg-line);
  position: sticky;
  top: 0;
  z-index: 20;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 8px;
  h1 {
    margin: 0;
    font-size: 17px;
    font-weight: 700;
    color: var(--reg-ink);
  }
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.ns-global-box {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 4px 0 10px;
  height: 32px;
  border-radius: 9px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
}
.ns-lbl {
  font-size: 12px;
  font-weight: 600;
  color: var(--reg-ink-mute);
}

.cmd-trigger {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 10px;
  border-radius: 9px;
  border: 1px solid var(--reg-line);
  background: var(--reg-surface);
  color: var(--reg-ink-mute);
  font-size: 12.5px;
  cursor: pointer;
  &:hover { border-color: var(--reg-line-ctl); color: var(--reg-ink); }
}
.cmd-key {
  font-size: 11px;
  padding: 1px 5px;
  border-radius: 5px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
}

.icon-btn {
  width: 32px;
  height: 32px;
  padding: 0;
}

.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  border: 1px solid var(--reg-line);
  border-radius: 999px;
  background: var(--reg-surface);
  padding: 3px 10px 3px 4px;
  cursor: pointer;
  &:hover { border-color: var(--reg-line-ctl); }
}
.avatar {
  width: 26px;
  height: 26px;
  border-radius: 999px;
  background: var(--reg-brand-deep);
  color: #fff;
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}
.u-info {
  display: flex;
  flex-direction: column;
  text-align: left;
  line-height: 1.15;
}
.u-name { font-size: 12.5px; font-weight: 600; color: var(--reg-ink); }
.u-role { font-size: 10.5px; color: var(--reg-ink-mute); }

.stage-body {
  padding: 18px 22px 26px;
  flex: 1;
}

.sso-boot-veil {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--reg-canvas);
}
.sso-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 32px 36px;
  background: var(--reg-surface);
  border: 1px solid var(--reg-line);
  border-radius: 16px;
}
.sso-spinner {
  width: 30px;
  height: 30px;
  border: 3px solid var(--reg-brand-wash);
  border-top-color: var(--reg-brand-deep);
  border-radius: 999px;
  animation: spin 0.8s linear infinite;
}
.sso-title { font-weight: 700; color: var(--reg-ink); }
.sso-sub { font-size: 12px; color: var(--reg-ink-mute); }
.sso-err { display: flex; flex-direction: column; align-items: center; gap: 8px; color: #b91c1c; font-size: 13px; }
@keyframes spin { to { transform: rotate(360deg); } }

.tab-stage-enter-active,
.tab-stage-leave-active {
  transition: opacity 140ms ease, transform 140ms ease;
}
.tab-stage-enter-from { opacity: 0; transform: translateY(4px); }
.tab-stage-leave-to { opacity: 0; }
</style>
