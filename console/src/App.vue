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
    <!-- 左侧精工导览侧栏 -->
    <aside class="app-sidebar">
      <div class="sidebar-brand" @click="activeTab = 'overview'">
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
          <div class="brand-sub">v2.0 云原生与 AI 控制面枢纽</div>
        </div>
      </div>

      <nav class="sidebar-nav">
        <div v-if="!sidebarCollapsed" class="nav-group-label">四维资产枢纽</div>
        <button
          v-for="tab in primaryTabs"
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

        <div v-if="!sidebarCollapsed" class="nav-group-label" style="margin-top: 16px">新一代控制面</div>
        <button
          v-for="tab in nextGenTabs"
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

        <template v-if="canWrite">
          <div v-if="!sidebarCollapsed" class="nav-group-label" style="margin-top: 16px">安全运维</div>
          <button
            class="side-item"
            :class="{ active: activeTab === 'security' }"
            title="用户与安全中心"
            @click="switchTab('security')"
          >
            <span class="side-icon violet">
              <el-icon><Lock /></el-icon>
            </span>
            <span v-if="!sidebarCollapsed" class="side-text">用户与安全中心</span>
          </button>
        </template>
      </nav>

      <!-- 侧栏底部集群实时态 -->
      <div class="sidebar-foot">
        <div v-if="!sidebarCollapsed" class="cluster-mini">
          <div class="mini-row">
            <span class="reg-pill ok" style="height: 22px; font-size: 11px">
              <i class="dot pulse" />{{ overview?.clusterMode === 'STANDALONE' ? '单节点运行' : `${overview?.clusterNodeCount ?? 1} 节点集群` }}
            </span>
            <span class="mono mini-port">:{{ overview?.grpcPort ?? 9009 }}</span>
          </div>
          <div class="mini-node mono" :title="overview?.nodeId">{{ overview?.nodeId || '自动识别中...' }}</div>
        </div>
        <el-tooltip v-else :content="`${overview?.clusterNodeCount ?? 1} 节点在线 · gRPC :${overview?.grpcPort ?? 9009}`" placement="right">
          <div class="mini-dot-only"><span class="dot-green" /></div>
        </el-tooltip>
      </div>
    </aside>

    <!-- 右侧 100% 全屏宽幅工作区 -->
    <div class="app-stage">
      <header class="stage-topbar">
        <div class="topbar-left">
          <el-button class="collapse-btn" size="small" text @click="sidebarCollapsed = !sidebarCollapsed">
            <el-icon size="18"><Expand v-if="sidebarCollapsed" /><Fold v-else /></el-icon>
          </el-button>
          <div class="page-heading">
            <h1>{{ currentMeta.title }}</h1>
            <el-tooltip :content="currentMeta.desc" placement="bottom">
              <span class="page-sub">{{ currentMeta.desc }}</span>
            </el-tooltip>
          </div>
        </div>

        <div class="topbar-right">
          <!-- 全局快捷命令面板入口 -->
          <button class="cmd-trigger" @click="cmdOpen = true" title="打开全局快速搜索 (Ctrl+K)">
            <el-icon><Search /></el-icon>
            <span class="cmd-placeholder">快速定位服务 / 配置...</span>
            <kbd class="cmd-key mono">Ctrl K</kbd>
          </button>

          <!-- 全局命名空间上下文切换器 -->
          <div class="ns-global-box" title="切换全局命名空间，自动同步微服务、前端应用与配置列表">
            <span class="ns-lbl">空间</span>
            <el-select v-model="globalNs" size="small" style="width: 128px" class="ns-select">
              <el-option label="全部空间" value="" />
              <el-option
                v-for="item in namespaces"
                :key="item.namespaceId"
                :label="item.namespaceName"
                :value="item.namespaceId"
              />
            </el-select>
          </div>

          <!-- 列表密度与自动刷新设置 -->
          <el-dropdown trigger="click" @command="onPrefCommand">
            <el-button size="small" class="icon-btn" title="列表密度与自动刷新设置">
              <el-icon><Setting /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled style="font-size: 11px; color: #94a3b8">列表视图密度</el-dropdown-item>
                <el-dropdown-item command="density:compact">{{ density === 'compact' ? '✓ ' : '' }}紧凑模式（高密度）</el-dropdown-item>
                <el-dropdown-item command="density:default">{{ density === 'default' ? '✓ ' : '' }}标准模式（推荐）</el-dropdown-item>
                <el-dropdown-item command="density:comfortable">{{ density === 'comfortable' ? '✓ ' : '' }}舒适模式（宽行距）</el-dropdown-item>
                <el-dropdown-item divided disabled style="font-size: 11px; color: #94a3b8">集群遥测轮询</el-dropdown-item>
                <el-dropdown-item command="poll:0">{{ pollSec === 0 ? '✓ ' : '' }}暂停自动刷新</el-dropdown-item>
                <el-dropdown-item command="poll:5">{{ pollSec === 5 ? '✓ ' : '' }}每 5 秒刷新</el-dropdown-item>
                <el-dropdown-item command="poll:10">{{ pollSec === 10 ? '✓ ' : '' }}每 10 秒刷新</el-dropdown-item>
                <el-dropdown-item command="poll:30">{{ pollSec === 30 ? '✓ ' : '' }}每 30 秒刷新</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>

          <el-tooltip content="立即刷新集群数据" placement="bottom">
            <el-button size="small" class="icon-btn" :loading="refreshing" @click="refreshMeta">
              <el-icon v-if="!refreshing"><Refresh /></el-icon>
            </el-button>
          </el-tooltip>

          <el-tooltip v-if="!isEmbedded" :content="isFullscreen ? '退出全屏' : '进入浏览器全屏视图'" placement="bottom">
            <el-button size="small" class="icon-btn" @click="toggleFullscreen">
              <el-icon><FullScreen /></el-icon>
            </el-button>
          </el-tooltip>

          <span
            v-if="viaGatewayAppId"
            class="reg-pill ok pqc-badge"
            :title="`集成嵌入模式：全流量经平台业务网关双向鉴权（${viaGatewayAppId} ↔ ${profile?.appKey || 'platform_ops'}）`"
          >
            <i class="dot pulse" />双向网关 · {{ viaGatewayAppId }}
          </span>
          <span
            v-else-if="profile?.authSource === 'APP_INTEGRATION'"
            class="reg-pill info pqc-badge"
            :title="`通过应用集成 (${profile.appKey}) 免密接入，审计精确记录操作人 ${profile.username}`"
          >
            <i class="dot" />应用集成免密
          </span>
          <span v-else class="reg-pill ok pqc-badge" title="全站采用 NIST ML-KEM-768 + ML-DSA-65 + AES-256-GCM 双向抗量子隧道">
            <i class="dot pulse" />{{ overview?.pqcMode === 'STRICT_PQC_ONLY' ? '抗量子单轨' : '后量子隧道' }}
          </span>

          <el-dropdown v-if="!isEmbedded" trigger="click" @command="onUserCommand">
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
                <el-dropdown-item v-if="profile?.authSource !== 'APP_INTEGRATION'" command="pwd">修改个人密码</el-dropdown-item>
                <el-dropdown-item command="logout" :divided="profile?.authSource !== 'APP_INTEGRATION'">安全退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <div v-else class="user-chip static-chip">
            <span class="avatar">{{ (profile?.displayName || profile?.username || '管').slice(0, 1).toUpperCase() }}</span>
            <span class="u-info">
              <span class="u-name">{{ profile?.displayName || profile?.username }}</span>
              <span class="u-role">{{ roleLabel }}</span>
            </span>
          </div>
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
            @refresh="refreshMeta"
            @navigate="onOverviewNavigate"
          />
          <ServicesTab
            v-else-if="activeTab === 'services'"
            key="services"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :initial-keyword="jumpKeyword"
            :can-write="canWrite"
            @update:global-ns="(v: string) => (globalNs = v)"
          />
          <FrontendTab
            v-else-if="activeTab === 'frontend'"
            key="frontend"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :initial-keyword="jumpKeyword"
            :can-write="canWrite"
            @update:global-ns="(v: string) => (globalNs = v)"
          />
          <ConfigsTab
            v-else-if="activeTab === 'configs'"
            key="configs"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :initial-keyword="jumpKeyword"
            :can-write="canWrite"
            @update:global-ns="(v: string) => (globalNs = v)"
          />
          <AiMeshTab
            v-else-if="activeTab === 'aiMesh'"
            key="aiMesh"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :can-write="canWrite"
            @update:global-ns="(v: string) => (globalNs = v)"
          />
          <GovernanceHubTab
            v-else-if="activeTab === 'governance'"
            key="governance"
            :namespaces="namespaces"
            :global-ns="globalNs"
            :can-write="canWrite"
            @update:global-ns="(v: string) => (globalNs = v)"
          />
          <TopologyRadarTab
            v-else-if="activeTab === 'topology'"
            key="topology"
            :namespaces="namespaces"
            :global-ns="globalNs"
            @update:global-ns="(v: string) => (globalNs = v)"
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

    <!-- 全局 Ctrl+K 命令面板 -->
    <CommandPalette v-model="cmdOpen" :can-write="canWrite" @jump="onCommandJump" />

    <!-- 居中模态框：自主改密 & 首次登录强改密 -->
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
  ArrowDown, Connection, Cpu, Document, Expand, Fold, FullScreen, Grid, Lock, MagicStick, Odometer, Refresh, Search, Setting, Share,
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
import FrontendTab from './components/FrontendTab.vue'
import ConfigsTab from './components/ConfigsTab.vue'
import AiMeshTab from './components/AiMeshTab.vue'
import GovernanceHubTab from './components/GovernanceHubTab.vue'
import TopologyRadarTab from './components/TopologyRadarTab.vue'
import UsersSecurityTab from './components/UsersSecurityTab.vue'
import CommandPalette, { type CommandTarget } from './components/CommandPalette.vue'

type TabKey = 'overview' | 'services' | 'frontend' | 'aiMesh' | 'configs' | 'governance' | 'topology' | 'security'
type Density = 'compact' | 'default' | 'comfortable'

const isEmbedded = ref(
  new URLSearchParams(window.location.search).get('embed') === '1' || window.self !== window.top
)
const ssoPending = ref(false)
const ssoError = ref('')
const viaGatewayAppId = ref('')

const authed = ref(Boolean(getToken()))
const profile = ref<UserSessionProfile | null>(null)
const activeTab = ref<TabKey>('overview')
const sidebarCollapsed = ref(isEmbedded.value)
const overview = ref<OverviewMetrics | null>(null)
const namespaces = ref<NamespaceItem[]>([])
const isFullscreen = ref(false)
const refreshing = ref(false)

const globalNs = ref('')
const jumpKeyword = ref('')
const cmdOpen = ref(false)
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

const primaryTabs = computed(() => [
  { key: 'overview' as TabKey, label: '态势总览', icon: Odometer, tone: 'blue' },
  { key: 'services' as TabKey, label: '后端微服务', icon: Cpu, tone: 'green', badge: overview.value?.serviceCount },
  { key: 'frontend' as TabKey, label: '前端微应用', icon: Grid, tone: 'cyan', badge: overview.value?.frontendAppCount },
  { key: 'aiMesh' as TabKey, label: 'AI & MCP 资产', icon: MagicStick, tone: 'violet', badge: overview.value?.aiAssetCount },
  { key: 'configs' as TabKey, label: '配置中心', icon: Document, tone: 'amber', badge: overview.value?.configCount },
])

const nextGenTabs = computed(() => [
  {
    key: 'governance' as TabKey,
    label: '流量 · 开关 · SVID',
    icon: Connection,
    tone: 'blue',
    badge: (overview.value?.featureFlagCount || 0) + (overview.value?.trafficPolicyCount || 0),
  },
  { key: 'topology' as TabKey, label: '全域拓扑 · 时间机器', icon: Share, tone: 'green' },
])

const pageMetaMap: Record<TabKey, { title: string; desc: string }> = {
  overview: { title: '态势总览', desc: '集群实时健康度、多节点拓扑与命名空间隔离概览' },
  services: { title: '后端微服务治理', desc: '实时实例展开治理、元数据标签编辑、批量摘流与推空保护' },
  frontend: { title: '前端微应用纳管', desc: '列表/卡片双视图、主动探活、上下游健康联动与灰度清单模拟' },
  aiMesh: { title: 'AI / MCP & A2A 资产平面', desc: '统一注册 MCP Server、A2A Agent 与模型端点，协议探活、能力发现与自托管 MCP 沙箱' },
  configs: { title: '抗量子配置中心', desc: 'ML-KEM-768 加密落库、双轨灰度发布、监听者 MD5 一致性矩阵与跨空间克隆' },
  governance: { title: '流量治理 · OpenFeature · 零信任 CA', desc: 'OpenFeature 特性开关与 SHA-256 分桶、流量策略与 Envoy xDS v3 编译、PQC-SPIFFE 身份颁发' },
  topology: { title: '四维全域拓扑 · 爆炸半径 · 时间机器', desc: '跨前端/AI/微服务/配置实时依赖图谱、变更前爆炸半径推演与 CloudEvents 1.0 事件回放' },
  security: { title: '用户与安全中心', desc: '安全态势、RBAC 角色与命名空间权限管理、全量操作审计' },
}
const currentMeta = computed(() => pageMetaMap[activeTab.value])

let timer: number | undefined

function switchTab(tab: TabKey) {
  jumpKeyword.value = ''
  activeTab.value = tab
}

function onOverviewNavigate(payload: TabKey | { tab: TabKey; namespaceId?: string; keyword?: string }) {
  if (typeof payload === 'string') {
    switchTab(payload)
    return
  }
  if (payload.namespaceId !== undefined) globalNs.value = payload.namespaceId
  jumpKeyword.value = payload.keyword || ''
  activeTab.value = payload.tab
}

function onCommandJump(target: CommandTarget) {
  if (target.namespaceId !== undefined) globalNs.value = target.namespaceId
  jumpKeyword.value = target.keyword || ''
  activeTab.value = target.tab
}

function onPrefCommand(cmd: string) {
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
  }
}

function onGlobalKeydown(e: KeyboardEvent) {
  if (!authed.value || forcedPwdReset.value) return
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault()
    cmdOpen.value = !cmdOpen.value
  }
}

function syncFullscreenState() {
  isFullscreen.value = Boolean(document.fullscreenElement)
}

async function toggleFullscreen() {
  try {
    if (!document.fullscreenElement) {
      await document.documentElement.requestFullscreen()
    } else {
      await document.exitFullscreen()
    }
  } catch {}
}

function onUserCommand(cmd: string) {
  if (cmd === 'pwd') openChangePwd(false)
  if (cmd === 'logout') logout()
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
    .map((s: string) => s.trim())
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
  // 立即从 URL 擦除一次性票据，避免残留在浏览器历史记录中
  window.history.replaceState(null, '', window.location.pathname + window.location.search)
  return ticket
}

async function exchangeSsoTicket(ticket: string) {
  if (!ticket) return
  ssoPending.value = true
  ssoError.value = ''
  try {
    const res = await registryApi.integrationLoginByTicket(ticket)
    setSession(res.token, res.username)
    profile.value = res
    authed.value = true
    ssoPending.value = false
    await refreshMeta()
    startPolling()
  } catch (e: any) {
    ssoError.value = e?.message || '应用集成票据校验失败'
    if (!isEmbedded.value) {
      ssoPending.value = false
      ElMessage.error(ssoError.value)
    }
  }
}

function requestParentSso() {
  if (!isEmbedded.value) return
  ssoPending.value = true
  ssoError.value = ''
  try {
    window.parent.postMessage({ type: 'dwl-registry-need-sso' }, '*')
  } catch {}
}

function onParentMessage(ev: MessageEvent) {
  if (!isTrustedParentOrigin(ev.origin)) return
  const msg = ev.data
  if (!msg || typeof msg !== 'object') return
  if (msg.type === 'dwl-registry-sso' && typeof msg.ticket === 'string' && msg.ticket.trim()) {
    // 仅在集成嵌入模式下启用全流量过业务网关（独立访问绝不启用 gatewayBridge）
    if (isEmbedded.value && msg.bidirectionalEnabled && msg.gatewayApiBase && msg.gatewayAppId && msg.gatewayAppKey) {
      setGatewayBridge({
        apiBase: String(msg.gatewayApiBase),
        appId: String(msg.gatewayAppId),
        appKey: String(msg.gatewayAppKey),
      })
      viaGatewayAppId.value = String(msg.gatewayAppId)
    } else {
      setGatewayBridge(null)
      viaGatewayAppId.value = ''
    }
    exchangeSsoTicket(msg.ticket.trim())
  }
  if (msg.type === 'dwl-registry-navigate' && typeof msg.tab === 'string') {
    activeTab.value = msg.tab as TabKey
  }
}

onMounted(async () => {
  document.addEventListener('fullscreenchange', syncFullscreenState)
  window.addEventListener('keydown', onGlobalKeydown)
  window.addEventListener('message', onParentMessage)
  setUnauthorizedHandler(() => {
    stopPolling()
    authed.value = false
    profile.value = null
    if (isEmbedded.value) {
      requestParentSso()
    }
  })
  setPwdResetRequiredHandler(() => {
    stopPolling()
    openChangePwd(true)
  })

  const hashTicket = readHashTicket()
  if (hashTicket) {
    await exchangeSsoTicket(hashTicket)
    return
  }

  if (isEmbedded.value) {
    // 嵌入主平台模式：优先通知宿主推送最新应用集成票据，做到零二次登录且身份与主平台实时一致
    ssoPending.value = true
    try {
      window.parent.postMessage({ type: 'dwl-registry-ready' }, '*')
    } catch {}
    // 兜底：若 2.5s 内宿主未推票但本地已有有效联邦会话，则自动恢复
    window.setTimeout(async () => {
      if (ssoPending.value && !ssoError.value && getToken()) {
        try {
          const me = await registryApi.me()
          profile.value = me
          authed.value = true
          ssoPending.value = false
          await refreshMeta()
          startPolling()
        } catch {
          requestParentSso()
        }
      }
    }, 2200)
    return
  }

  if (authed.value) {
    try {
      const me = await registryApi.me()
      profile.value = me
      if (me.pwdResetRequired) {
        openChangePwd(true)
      } else {
        await refreshMeta()
        startPolling()
      }
    } catch {
      logout()
    }
  }
})

onBeforeUnmount(() => {
  stopPolling()
  document.removeEventListener('fullscreenchange', syncFullscreenState)
  window.removeEventListener('keydown', onGlobalKeydown)
  window.removeEventListener('message', onParentMessage)
})
</script>

<style scoped lang="scss">
.starhub-app {
  width: 100vw;
  min-height: 100vh;
  display: flex;
  background: var(--reg-canvas);
}

.sso-boot-veil {
  width: 100vw;
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--reg-canvas);
}

.sso-card {
  padding: 28px 34px;
  border-radius: 16px;
  background: var(--reg-surface);
  border: 1px solid var(--reg-line);
  box-shadow: var(--reg-shadow-raised);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  text-align: center;
  max-width: 460px;
}

.sso-spinner {
  width: 34px;
  height: 34px;
  border-radius: 999px;
  border: 3px solid var(--reg-brand-wash);
  border-top-color: var(--reg-brand-deep);
  animation: sso-spin 800ms linear infinite;
}

@keyframes sso-spin {
  to { transform: rotate(360deg); }
}

.sso-title { font-size: 15.5px; font-weight: 700; color: var(--reg-ink); }
.sso-sub { font-size: 12px; color: var(--reg-ink-mute); }
.sso-err {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: var(--reg-coral-fg);
  font-size: 12.5px;
}

.user-chip.static-chip {
  cursor: default;
  padding-right: 12px;
  &:hover {
    border-color: var(--reg-line);
    background: var(--reg-surface);
  }
}

.app-sidebar {
  position: sticky;
  top: 0;
  height: 100vh;
  width: 232px;
  flex-shrink: 0;
  background: var(--reg-surface);
  border-right: 1px solid var(--reg-line);
  display: flex;
  flex-direction: column;
  transition: width 220ms cubic-bezier(0.16, 1, 0.3, 1);
  z-index: 30;
}

.starhub-app.collapsed .app-sidebar {
  width: 70px;
}

.sidebar-brand {
  height: 60px;
  padding: 0 16px;
  display: flex;
  align-items: center;
  gap: 11px;
  border-bottom: 1px solid var(--reg-line);
  cursor: pointer;
}

.brand-logo {
  width: 34px;
  height: 34px;
  flex-shrink: 0;
  svg { width: 100%; height: 100%; display: block; }
}

.brand-meta {
  overflow: hidden;
  white-space: nowrap;
  .brand-cn { font-size: 15.5px; font-weight: 700; color: var(--reg-ink); letter-spacing: 0.02em; }
  .brand-sub { font-size: 11px; color: var(--reg-ink-mute); margin-top: 1px; }
}

.sidebar-nav {
  flex: 1;
  padding: 14px 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  overflow-y: auto;
}

.nav-group-label {
  padding: 6px 10px 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--reg-ink-mute);
}

.side-item {
  width: 100%;
  height: 40px;
  padding: 0 10px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--reg-ink-body);
  font-family: var(--reg-font-sans);
  font-size: 13.5px;
  font-weight: 600;
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
  transition: background-color 140ms ease-out, color 140ms ease-out;
  &:hover {
    background: var(--reg-sunken);
    color: var(--reg-ink);
  }
  &.active {
    background: var(--reg-brand-wash);
    color: var(--reg-brand-deep);
  }
}

.side-icon {
  width: 28px;
  height: 28px;
  border-radius: 8px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  font-size: 15px;
  &.blue { background: var(--reg-blue-bg); color: var(--reg-blue-fg); }
  &.green { background: var(--reg-green-bg); color: var(--reg-green-fg); }
  &.cyan { background: var(--reg-cyan-bg); color: var(--reg-cyan-fg); }
  &.amber { background: var(--reg-amber-bg); color: var(--reg-amber-fg); }
  &.violet { background: var(--reg-violet-bg); color: var(--reg-violet-fg); }
}

.side-text {
  flex: 1;
  text-align: left;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.side-badge {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
  background: rgba(43, 69, 197, 0.08);
  color: var(--reg-brand-deep);
}

.sidebar-foot {
  padding: 12px;
  border-top: 1px solid var(--reg-line);
}

.cluster-mini {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--reg-sunken);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.mini-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.mini-port,
.mini-node {
  font-size: 11px;
  color: var(--reg-ink-mute);
}

.mini-node {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.mini-dot-only {
  display: flex;
  justify-content: center;
  padding: 6px 0;
  .dot-green {
    width: 10px;
    height: 10px;
    border-radius: 999px;
    background: #008a45;
  }
}

.app-stage {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.stage-topbar {
  position: sticky;
  top: 0;
  z-index: 25;
  height: 60px;
  padding: 0 22px 0 14px;
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: blur(12px);
  border-bottom: 1px solid var(--reg-line);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.collapse-btn {
  padding: 6px;
  color: var(--reg-ink-body);
}

.page-heading {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
  h1 {
    margin: 0;
    font-size: 16.5px;
    font-weight: 700;
    color: var(--reg-ink);
    white-space: nowrap;
  }
  .page-sub {
    font-size: 12px;
    color: var(--reg-ink-mute);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.cmd-trigger {
  height: 32px;
  padding: 0 8px 0 10px;
  border-radius: 9px;
  border: 1px solid var(--reg-line);
  background: var(--reg-sunken);
  color: var(--reg-ink-mute);
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  font-size: 12.5px;
  transition: all 140ms ease-out;
  &:hover {
    border-color: var(--reg-line-ctl);
    background: #ffffff;
    color: var(--reg-ink);
  }
  .cmd-key {
    font-size: 10.5px;
    padding: 2px 5px;
    border-radius: 5px;
    background: #ffffff;
    border: 1px solid var(--reg-line);
    color: var(--reg-ink-mute);
  }
}

.ns-global-box {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 4px 2px 10px;
  border-radius: 9px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
  .ns-lbl {
    font-size: 11.5px;
    font-weight: 700;
    color: var(--reg-ink-mute);
  }
  :deep(.el-select__wrapper) {
    box-shadow: none !important;
    background: transparent !important;
    min-height: 26px;
    padding: 0 6px;
  }
}

.icon-btn {
  padding: 6px 8px;
}

.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 3px 9px 3px 4px;
  border-radius: 999px;
  border: 1px solid var(--reg-line);
  background: var(--reg-surface);
  cursor: pointer;
  transition: border-color 140ms ease-out, background-color 140ms ease-out;
  &:hover {
    border-color: var(--reg-line-ctl);
    background: var(--reg-sunken);
  }
  .avatar {
    width: 26px;
    height: 26px;
    border-radius: 999px;
    background: var(--reg-brand-deep);
    color: #ffffff;
    font-size: 11.5px;
    font-weight: 700;
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }
  .u-info {
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    line-height: 1.12;
    .u-name { font-size: 12.5px; font-weight: 600; color: var(--reg-ink); }
    .u-role { font-size: 10px; color: var(--reg-ink-mute); }
  }
}

.stage-body {
  flex: 1;
  width: 100%;
  padding: 18px 22px 32px;
}

@media (max-width: 1280px) {
  .page-heading .page-sub { display: none; }
  .cmd-trigger .cmd-placeholder { display: none; }
  .pqc-badge { display: none; }
}

@media (max-width: 960px) {
  .app-sidebar { width: 68px; }
}
</style>
