<template>
  <div class="starhub-login">
    <!-- 全屏 60fps 实时交互星轨粒子背景 -->
    <QuantumCanvasBg :density="72" :interactive="true" />
    <div class="ambient-mesh" />

    <!-- 顶部通栏：品牌印章 + 实时量子通道状态 -->
    <header class="login-topbar">
      <div class="brand-lockup">
        <div class="star-mark" aria-hidden="true">
          <svg viewBox="0 0 36 36" fill="none">
            <rect x="2" y="2" width="32" height="32" rx="10" fill="url(#markBg)" />
            <circle cx="18" cy="18" r="9.5" stroke="rgba(255,255,255,0.28)" stroke-width="1.2" stroke-dasharray="3 3" />
            <circle cx="18" cy="10.5" r="2.6" fill="#2dd4bf" />
            <circle cx="11.5" cy="22.5" r="2.4" fill="#93c5fd" />
            <circle cx="24.5" cy="22.5" r="2.4" fill="#c4b5fd" />
            <circle cx="18" cy="18" r="3.1" fill="#ffffff" />
            <path d="M18 13.1V14.9M13.6 21.1L15.4 19.7M22.4 21.1L20.6 19.7" stroke="#ffffff" stroke-width="1.4" stroke-linecap="round" />
            <defs>
              <linearGradient id="markBg" x1="2" y1="2" x2="34" y2="34">
                <stop stop-color="#2b45c5" />
                <stop offset="1" stop-color="#0f766e" />
              </linearGradient>
            </defs>
          </svg>
        </div>
        <div>
          <div class="brand-title">星枢 · XingShu</div>
          <div class="brand-desc">服务注册与配置中心</div>
        </div>
      </div>

      <div class="tunnel-pill" :class="pqcState.ready ? 'ready' : 'loading'">
        <span class="pulse-dot" />
        <span>{{ pqcState.ready ? '抗量子单轨加密隧道已就绪' : '正在建立后量子安全握手...' }}</span>
        <span v-if="pqcState.ready" class="mono sid-tag">{{ pqcState.sid.slice(0, 12) }}</span>
      </div>
    </header>

    <!-- 中央全屏黄金内容舞台 -->
    <main class="login-stage">
      <!-- 左侧：品牌主视觉与核心架构能力 -->
      <section class="hero-showcase">
        <div class="hero-tag">
          <span class="tag-dot" />
          <span>XingShu Registry · 独立高并发基础设施底座</span>
        </div>

        <h1 class="hero-heading">
          万级服务实时调度，<br />
          前后端全域统一纳管。
        </h1>

        <p class="hero-lead">
          集成了 gRPC 双向长连接服务发现、动态多节点高可用集群、抗量子单轨配置中心与微前端灰度路由的独立控制平面，开箱支持集群内自动发现与集群外单/多节点弹性部署。
        </p>

        <div class="feature-list">
          <div class="feature-row">
            <div class="f-icon blue"><el-icon><Connection /></el-icon></div>
            <div>
              <div class="f-title">万级实例毫秒感知与推空保护</div>
              <div class="f-desc">HTTP/2 双向流断连即摘流，180 毫秒窗口合并推送防风暴，低于 30% 自动熔断护航。</div>
            </div>
          </div>

          <div class="feature-row">
            <div class="f-icon teal"><el-icon><Lock /></el-icon></div>
            <div>
              <div class="f-title">全链路后量子严格单轨加密</div>
              <div class="f-desc">ML-KEM-768 密钥封装与 ML-DSA-65 签章验签，登录与业务报文全程密文并拦截重放。</div>
            </div>
          </div>

          <div class="feature-row">
            <div class="f-icon violet"><el-icon><Grid /></el-icon></div>
            <div>
              <div class="f-title">微前端与多端应用一体化巡检</div>
              <div class="f-desc">统一纳管微前端子应用、官网、H5 与小程序，实时主动探活并按租户动态灰度分流。</div>
            </div>
          </div>
        </div>
      </section>

      <!-- 右侧：悬浮精工中文登录舱 -->
      <section class="auth-panel-wrap">
        <div class="auth-panel">
          <div class="panel-top-glow" />
          <div class="panel-head">
            <h2>星枢统一鉴权登录</h2>
            <p>支持独立运维账号登录，或通过企业应用集成凭证 (AppKey / AppSecret) 认证</p>
          </div>

          <div class="auth-mode-tabs">
            <button type="button" :class="{ active: loginMode === 'local' }" @click="loginMode = 'local'">
              独立运维账号
            </button>
            <button type="button" :class="{ active: loginMode === 'integration' }" @click="loginMode = 'integration'">
              应用集成认证
            </button>
          </div>

          <el-form v-if="loginMode === 'integration'" :model="intForm" label-position="top" class="star-form" @submit.prevent="handleIntegrationLogin">
            <a v-if="ssoPortalUrl" class="platform-sso-link" :href="ssoPortalUrl">
              <span>前往统一运营管控台一键免密进入</span>
              <span class="arrow">→</span>
            </a>

            <div class="or-divider"><span>使用集成应用凭证 (AppKey / AppSecret)</span></div>

            <el-form-item label="集成应用标识 (AppKey)">
              <el-input
                v-model="intForm.appKey"
                placeholder="例如 platform_ops"
                size="large"
                :prefix-icon="Connection"
              />
            </el-form-item>

            <el-form-item label="集成应用密钥 (AppSecret)">
              <el-input
                v-model="intForm.appSecret"
                type="password"
                show-password
                placeholder="请输入集成应用密钥"
                size="large"
                :prefix-icon="Key"
                @keyup.enter="handleIntegrationLogin"
              />
            </el-form-item>

            <el-form-item label="审计操作人标识（可选）">
              <el-input
                v-model="intForm.operatorName"
                placeholder="用于审计留痕，如 ops_zhang"
                size="large"
                :prefix-icon="User"
                @keyup.enter="handleIntegrationLogin"
              />
            </el-form-item>

            <button type="submit" class="enter-btn" :disabled="loading">
              <span class="sheen" />
              <el-icon v-if="loading" class="is-loading"><Loading /></el-icon>
              <span>{{ loading ? '正在校验应用集成凭证...' : '应用集成鉴权登录' }}</span>
            </button>
          </el-form>

          <el-form v-else :model="form" label-position="top" class="star-form" @submit.prevent="handleLogin">
            <el-form-item label="管理员账号">
              <el-input
                v-model="form.username"
                placeholder="请输入登录账号"
                size="large"
                autocomplete="username"
                :prefix-icon="User"
              />
            </el-form-item>

            <el-form-item label="登录密码">
              <el-input
                v-model="form.password"
                type="password"
                show-password
                placeholder="请输入登录密码"
                size="large"
                autocomplete="current-password"
                :prefix-icon="Key"
                @keyup.enter="handleLogin"
              />
            </el-form-item>

            <button type="submit" class="enter-btn" :disabled="loading">
              <span class="sheen" />
              <el-icon v-if="loading" class="is-loading"><Loading /></el-icon>
              <span>{{ loading ? '正在通过抗量子隧道验证...' : '进入星枢控制台' }}</span>
            </button>
          </el-form>

          <!-- 实时安全校验回执 -->
          <div class="verify-box">
            <div class="verify-item">
              <span class="vk">安全运行模式</span>
              <span class="vv ok">严格抗量子单轨</span>
            </div>
            <div class="verify-item">
              <span class="vk">公钥背书验签</span>
              <span class="vv mono" :class="pqcState.ready ? 'ok' : ''">
                {{ pqcState.ready ? `已通过 (${pqcState.dsaKid})` : '校验中...' }}
              </span>
            </div>
            <div class="verify-item">
              <span class="vk">通信加密协议</span>
              <span class="vv mono">ML-KEM-768 / AES-256-GCM</span>
            </div>
          </div>
        </div>
      </section>
    </main>

    <footer class="login-footer">
      <span>XingShu Registry · 星枢服务注册与配置中心</span>
      <span class="sep">·</span>
      <span class="mono">gRPC HTTP/2 :9009</span>
      <span class="sep">·</span>
      <span>动态多节点高可用架构</span>
    </footer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Connection, Grid, Key, Loading, Lock, User } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import QuantumCanvasBg from './QuantumCanvasBg.vue'
import { registryApi, setSession, type UserSessionProfile } from '../api/registry'
import { ensurePqcSession } from '../api/pqcTransport'

const emit = defineEmits<{ (e: 'authenticated', profile: UserSessionProfile): void }>()

const ssoPortalUrl = String((import.meta as any).env?.VITE_SSO_PORTAL_URL || '').trim()
const loading = ref(false)
const loginMode = ref<'integration' | 'local'>('local')
const form = reactive({
  username: 'dwladmin',
  password: '',
})
const intForm = reactive({
  appKey: 'platform_ops',
  appSecret: '',
  operatorName: '',
})

const pqcState = reactive({
  ready: false,
  sid: '',
  kemKid: '',
  dsaKid: '',
})

onMounted(async () => {
  try {
    const sess = await ensurePqcSession()
    pqcState.ready = true
    pqcState.sid = sess.sid
    pqcState.kemKid = sess.kemKid
    pqcState.dsaKid = sess.dsaKid
  } catch {
    // 提交时自动重连握手
  }
})

async function handleLogin() {
  if (!form.username.trim() || !form.password) {
    ElMessage.warning('请输入完整的管理员账号与登录密码')
    return
  }
  loading.value = true
  try {
    const res = await registryApi.login(form.username.trim(), form.password)
    setSession(res.token, res.username)
    emit('authenticated', res)
  } catch (e: any) {
    ElMessage.error(e?.message || '登录验证失败，请检查账号或密码')
  } finally {
    loading.value = false
  }
}

async function handleIntegrationLogin() {
  if (!intForm.appKey.trim() || !intForm.appSecret.trim()) {
    ElMessage.warning('请输入完整的集成应用 AppKey 与 AppSecret')
    return
  }
  loading.value = true
  try {
    const res = await registryApi.integrationLoginByApp(
      intForm.appKey.trim(),
      intForm.appSecret.trim(),
      intForm.operatorName.trim()
    )
    setSession(res.token, res.username)
    emit('authenticated', res)
  } catch (e: any) {
    ElMessage.error(e?.message || '应用集成凭证验证失败')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped lang="scss">
.starhub-login {
  position: relative;
  width: 100vw;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  background: #060a14;
  color: #f1f5f9;
  overflow: hidden;
}

.auth-mode-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  padding: 4px;
  margin-bottom: 18px;
  border-radius: 11px;
  background: rgba(15, 23, 42, 0.72);
  border: 1px solid rgba(148, 163, 184, 0.16);
  button {
    height: 34px;
    border: 0;
    border-radius: 8px;
    background: transparent;
    color: #94a3b8;
    font-size: 13px;
    font-weight: 600;
    cursor: pointer;
    transition: all 150ms ease-out;
    &.active {
      background: linear-gradient(135deg, #2b45c5 0%, #1d4ed8 100%);
      color: #ffffff;
      box-shadow: 0 4px 12px rgba(43, 69, 197, 0.35);
    }
  }
}

.platform-sso-link {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 11px 14px;
  margin-bottom: 14px;
  border-radius: 11px;
  background: linear-gradient(135deg, rgba(15, 118, 110, 0.28), rgba(43, 69, 197, 0.28));
  border: 1px solid rgba(45, 212, 191, 0.42);
  color: #e2f9f5;
  font-size: 13px;
  font-weight: 600;
  text-decoration: none;
  transition: transform 140ms ease-out, border-color 140ms ease-out;
  &:hover {
    transform: translateY(-1px);
    border-color: rgba(45, 212, 191, 0.72);
  }
  .arrow { font-size: 15px; }
}

.or-divider {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  font-size: 11.5px;
  color: #64748b;
  &::before, &::after {
    content: '';
    flex: 1;
    height: 1px;
    background: rgba(148, 163, 184, 0.18);
  }
}

.ambient-mesh {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(148, 163, 184, 0.045) 1px, transparent 1px),
    linear-gradient(90deg, rgba(148, 163, 184, 0.045) 1px, transparent 1px);
  background-size: 48px 48px;
  mask-image: radial-gradient(ellipse 85% 80% at 50% 45%, #000 35%, transparent 100%);
  pointer-events: none;
}

.login-topbar {
  position: relative;
  z-index: 5;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 26px 48px;
  gap: 16px;
}

.brand-lockup {
  display: flex;
  align-items: center;
  gap: 14px;
}

.star-mark {
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  svg { width: 100%; height: 100%; display: block; }
}

.brand-title {
  font-size: 19px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: #ffffff;
  line-height: 1.2;
}

.brand-desc {
  font-size: 12px;
  color: #94a3b8;
  margin-top: 2px;
}

.tunnel-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 14px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.72);
  border: 1px solid rgba(148, 163, 184, 0.22);
  backdrop-filter: blur(10px);
  font-size: 12.5px;
  color: #cbd5e1;
  .pulse-dot {
    width: 8px;
    height: 8px;
    border-radius: 999px;
    background: #fbbf24;
  }
  .sid-tag {
    padding: 2px 7px;
    border-radius: 6px;
    background: rgba(45, 212, 191, 0.14);
    color: #5eead4;
    font-size: 11px;
  }
  &.ready {
    border-color: rgba(45, 212, 191, 0.36);
    color: #e2e8f0;
    .pulse-dot {
      background: #2dd4bf;
      box-shadow: 0 0 10px #2dd4bf;
    }
  }
}

.login-stage {
  position: relative;
  z-index: 5;
  flex: 1;
  width: 100%;
  max-width: 1480px;
  margin: 0 auto;
  padding: 16px 48px 24px;
  display: grid;
  grid-template-columns: 1.2fr 440px;
  align-items: center;
  gap: 64px;
}

.hero-showcase {
  display: flex;
  flex-direction: column;
  gap: 22px;
  animation: reg-fade-up 420ms cubic-bezier(0.16, 1, 0.3, 1) both;
}

.hero-tag {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  align-self: flex-start;
  padding: 6px 14px;
  border-radius: 999px;
  background: rgba(58, 91, 248, 0.14);
  border: 1px solid rgba(96, 165, 250, 0.28);
  font-size: 13px;
  font-weight: 500;
  color: #bfdbfe;
  .tag-dot {
    width: 6px;
    height: 6px;
    border-radius: 999px;
    background: #60a5fa;
  }
}

.hero-heading {
  margin: 0;
  font-size: clamp(32px, 3.6vw, 48px);
  font-weight: 700;
  line-height: 1.2;
  letter-spacing: -0.025em;
  color: #ffffff;
  text-wrap: balance;
}

.hero-lead {
  margin: 0;
  max-width: 600px;
  font-size: 15px;
  line-height: 1.75;
  color: #a5b4cc;
  text-wrap: pretty;
}

.feature-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 6px;
  max-width: 580px;
}

.feature-row {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  padding: 14px 16px;
  border-radius: 14px;
  background: rgba(15, 23, 42, 0.56);
  border: 1px solid rgba(148, 163, 184, 0.14);
  backdrop-filter: blur(8px);
  transition: transform 200ms cubic-bezier(0.16, 1, 0.3, 1), border-color 200ms ease-out;
  &:hover {
    transform: translateX(4px);
    border-color: rgba(96, 165, 250, 0.35);
  }
}

.f-icon {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  font-size: 17px;
  &.blue { background: rgba(58, 91, 248, 0.22); color: #93c5fd; }
  &.teal { background: rgba(15, 118, 110, 0.28); color: #5eead4; }
  &.violet { background: rgba(124, 58, 237, 0.24); color: #c4b5fd; }
}

.f-title {
  font-size: 14px;
  font-weight: 600;
  color: #f8fafc;
}

.f-desc {
  margin-top: 4px;
  font-size: 13px;
  line-height: 1.55;
  color: #94a3b8;
}

.auth-panel-wrap {
  animation: reg-fade-up 480ms cubic-bezier(0.16, 1, 0.3, 1) 80ms both;
}

.auth-panel {
  position: relative;
  width: 100%;
  background: rgba(254, 254, 255, 0.97);
  border-radius: 20px;
  padding: 34px 32px 28px;
  color: var(--reg-ink);
  box-shadow: 0 32px 80px rgba(0, 0, 0, 0.52), 0 0 0 1px rgba(255, 255, 255, 0.14);
  overflow: hidden;
}

.panel-top-glow {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: linear-gradient(90deg, #2b45c5 0%, #0f766e 100%);
}

.panel-head {
  margin-bottom: 24px;
  h2 {
    margin: 0;
    font-size: 22px;
    font-weight: 700;
    color: var(--reg-ink);
  }
  p {
    margin: 6px 0 0;
    font-size: 13px;
    line-height: 1.5;
    color: var(--reg-ink-mute);
  }
}

.star-form :deep(.el-form-item__label) {
  font-weight: 600;
  font-size: 13.5px;
  color: var(--reg-ink-body);
}

.star-form :deep(.el-input__wrapper) {
  height: 44px;
  border-radius: 11px;
  background: #f8fafe;
  box-shadow: 0 0 0 1px #cbd5e1 inset;
  transition: box-shadow 160ms ease-out, background-color 160ms ease-out;
  &.is-focus {
    background: #ffffff;
    box-shadow: 0 0 0 1.5px var(--reg-brand-deep) inset, 0 0 0 4px rgba(43, 69, 197, 0.12);
  }
}

.enter-btn {
  position: relative;
  overflow: hidden;
  width: 100%;
  height: 46px;
  margin-top: 8px;
  border: 0;
  border-radius: 12px;
  background: linear-gradient(135deg, #2b45c5 0%, #1e3a8a 100%);
  color: #ffffff;
  font-family: var(--reg-font-sans);
  font-size: 15px;
  font-weight: 600;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  transition: transform 150ms cubic-bezier(0.16, 1, 0.3, 1), filter 160ms ease-out;
  &:hover:not(:disabled) {
    transform: translateY(-1px);
    filter: brightness(1.08);
    .sheen { transform: translateX(280%); }
  }
  &:active:not(:disabled) {
    transform: scale(0.985);
  }
  &:disabled {
    opacity: 0.72;
    cursor: wait;
  }
}

.sheen {
  position: absolute;
  top: 0;
  left: -60%;
  width: 45%;
  height: 100%;
  background: linear-gradient(90deg, transparent, rgba(255, 255, 255, 0.28), transparent);
  transform: skewX(-20deg);
  transition: transform 560ms cubic-bezier(0.16, 1, 0.3, 1);
  pointer-events: none;
}

.verify-box {
  margin-top: 22px;
  padding: 14px 16px;
  border-radius: 12px;
  background: #f3f6fc;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.verify-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
  .vk { color: var(--reg-ink-mute); }
  .vv { color: var(--reg-ink-body); font-weight: 600; }
  .vv.ok { color: var(--reg-green-fg); }
}

.login-footer {
  position: relative;
  z-index: 5;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 18px 24px;
  font-size: 12px;
  color: #64748b;
  .sep { opacity: 0.4; }
}

@media (max-width: 1060px) {
  .login-topbar { padding: 20px 24px; }
  .login-stage {
    grid-template-columns: 1fr;
    gap: 32px;
    padding: 12px 24px 28px;
  }
  .auth-panel { max-width: 460px; margin: 0 auto; }
}
</style>
