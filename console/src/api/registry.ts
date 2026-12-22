import {
  decryptPqcResponseBody,
  encryptPqcRequestBody,
  ensurePqcSession,
  gatewayAuthHeaders,
  invalidatePqcSession,
  resolveOpsUrl,
} from './pqcTransport'

const TOKEN_KEY = 'dwl_registry_admin_token'
const USER_KEY = 'dwl_registry_admin_user'

let unauthorizedHandler: (() => void) | null = null
let pwdResetRequiredHandler: (() => void) | null = null

export function setUnauthorizedHandler(fn: () => void) {
  unauthorizedHandler = fn
}

export function setPwdResetRequiredHandler(fn: () => void) {
  pwdResetRequiredHandler = fn
}

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

export function getSavedUser(): string {
  return localStorage.getItem(USER_KEY) || ''
}

export function setSession(token: string, username: string) {
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USER_KEY, username)
}

export function clearSession() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USER_KEY)
}

async function req<T>(path: string, init?: RequestInit, retried = false): Promise<T> {
  const session = await ensurePqcSession()
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'X-Pqc-Sid': session.sid,
    'X-Pqc-Accept': 'pqc-v1',
    ...gatewayAuthHeaders(),
    ...((init?.headers as Record<string, string>) || {}),
  }
  const token = getToken()
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  let bodyToSend = init?.body
  if (typeof bodyToSend === 'string' && bodyToSend.length > 0) {
    const encReq = await encryptPqcRequestBody(session, bodyToSend)
    bodyToSend = encReq.body
    Object.assign(headers, encReq.headers)
  }

  const res = await fetch(resolveOpsUrl(path), { ...init, headers, body: bodyToSend })
  if (res.status === 428 && !retried) {
    invalidatePqcSession()
    return req<T>(path, init, true)
  }

  let json = await res.json().catch(() => null)
  if (json && json.v === 'pqc-v1' && json.ciphertext) {
    json = await decryptPqcResponseBody(session, json)
  }

  if (res.status === 401) {
    clearSession()
    unauthorizedHandler?.()
    throw new Error(json?.message || '登录状态已失效，请重新登录')
  }
  if (json?.code === 40301) {
    pwdResetRequiredHandler?.()
    throw new Error(json.message || '首次登录必须先修改初始密码')
  }
  if (!json || json.code !== 200) {
    throw new Error(json?.message || json?.msg || `请求失败 (${res.status})`)
  }
  return json.data as T
}

export interface UserSessionProfile {
  username: string
  displayName: string
  roleCode: 'SUPER_ADMIN' | 'OPERATOR' | 'VIEWER'
  allowedNamespaces: string
  pwdResetRequired: boolean
  authSource?: 'LOCAL' | 'APP_INTEGRATION'
  appKey?: string
  nodeId?: string
}

export interface IntegratedAppItem {
  id: number
  appKey: string
  appName: string
  secretPrefix: string
  signAlg: string
  allowedRoles: string
  allowedNamespaces: string
  allowedOrigins: string
  status: number
  callCount: number
  lastUsedAt?: string
  remark?: string
  bidirectionalEnabled?: boolean
  gatewayBaseUrl?: string
  gatewayRoutePrefix?: string
  gatewayAppId?: string
  gatewayKeyPrefix?: string
  gatewayKeyConfigured?: boolean
  createBy?: string
  createTime?: string
}

export interface ClusterNodeItem {
  nodeId: string
  podIp: string
  grpcPort: number
  activeGrpcStreams: number
  serviceCount: number
  instanceCount: number
  healthyInstanceCount: number
  heapUsedMb: number
  heapMaxMb: number
  uptimeSec: number
  lastHeartbeatMs: number
  status: string
  self?: boolean
}

export interface OverviewMetrics {
  nodeId: string
  uptimeSec: number
  grpcRunning: boolean
  grpcPort: number
  dbReady: boolean
  clusterSyncActive: boolean
  clusterMode?: 'STANDALONE' | 'CLUSTER'
  activeWsSessions: number
  clusterNodeCount?: number
  clusterTotalGrpcStreams?: number
  clusterNodes?: ClusterNodeItem[]
  serviceCount: number
  instanceCount: number
  healthyInstanceCount: number
  configCount: number
  frontendAppCount: number
  frontendHealthyCount: number
  userCount: number
  encryptedConfigCount: number
  pqcEnabled: boolean
  pqcMode?: string
  registerTotal: number
  deregisterTotal: number
  heartbeatTotal: number
  discoverReadTotal: number
  pushEventsRequested: number
  pushBatchesEmitted: number
  pushCoalesceSavedPct: number
  pushFramesDelivered: number
  protectTriggeredTotal: number
  configPublishTotal: number
  configReadTotal: number
  heapUsedMb: number
  heapMaxMb: number
  pushCoalesceMs: number
  defaultProtectThreshold: number
}

export interface NamespaceItem {
  id?: number
  namespaceId: string
  namespaceName: string
  description: string
  status: number
  configCount: number
  serviceCount: number
}

export interface ServiceSummary {
  namespaceId: string
  groupName: string
  serviceName: string
  serviceKey: string
  totalCount: number
  healthyCount: number
  protectThreshold: number
  protectTriggered: boolean
  revision: number
  updatedAtMs: number
}

export interface InstanceItem {
  namespaceId: string
  groupName: string
  serviceName: string
  instanceId: string
  ip: string
  port: number
  weight: number
  healthy: boolean
  enabled: boolean
  ephemeral: boolean
  clusterName: string
  metadata: Record<string, string>
  lastBeatMs: number
  ownerNodeId: string
}

export interface ServiceSnapshot {
  namespaceId: string
  groupName: string
  serviceName: string
  revision: number
  totalCount: number
  healthyCount: number
  protectThreshold: number
  protectTriggered: boolean
  instances: InstanceItem[]
}

export interface ConfigItem {
  id: number
  namespaceId: string
  groupName: string
  dataId: string
  content: string
  contentType: string
  md5: string
  revision: number
  encrypted?: boolean
  description: string
  updateBy: string
  updateTime: string
  watcherCount?: number
}

export interface ConfigHistory {
  id: number
  namespaceId: string
  groupName: string
  dataId: string
  content: string
  contentType: string
  md5: string
  revision: number
  encrypted?: boolean
  opType: string
  changeSummary: string
  operator: string
  createTime: string
}

export interface RegistryUserItem {
  id: number
  username: string
  displayName: string
  roleCode: 'SUPER_ADMIN' | 'OPERATOR' | 'VIEWER'
  allowedNamespaces: string
  status: number
  pwdResetRequired: boolean
  tokenVersion: number
  lastLoginAt?: string
  lastLoginIp?: string
  createTime?: string
}

export interface AuditLogItem {
  id: number
  operator: string
  roleCode: string
  clientIp: string
  category: string
  action: string
  target: string
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH'
  result: string
  detail: string
  createTime: string
}

export interface SecuritySummary {
  pqcMode?: string
  pqcAlgorithm: string
  pqcTransportTunnel?: string
  kemKid?: string
  dsaKid?: string
  encryptedReqCount?: number
  encryptedRespCount?: number
  envelopePrefix: string
  passwordHash: string
  bruteForcePolicy: string
  pwdResetGuard: string
  tokenRevocation: string
  wafShield?: string
  dataPlaneIsolation: string
  userCount: number
  integratedAppCount?: number
  encryptedConfigCount: number
  highRiskAudit24h: number
}

export interface FrontendAppItem {
  id?: number
  namespaceId: string
  appCode: string
  appName: string
  appType: 'QIANKUN_MICRO_APP' | 'STANDALONE_WEB' | 'H5_APP' | 'MINIAPP'
  entryUrl: string
  activeRule: string
  healthUrl: string
  version: string
  grayVersion: string
  grayEntryUrl: string
  grayRules: string
  upstreamServices: string
  enabled: boolean
  healthStatus: 'HEALTHY' | 'DEGRADED' | 'DOWN' | 'UNKNOWN'
  lastLatencyMs: number
  lastHttpStatus: number
  lastCheckTime?: string
  lastError?: string
  description: string
  updateBy?: string
  upstreamSummary?: string[]
}

export const registryApi = {
  login(username: string, password: string) {
    return req<UserSessionProfile & { token: string; expiresInSec: number }>('/v1/ops/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    })
  },
  integrationLoginByTicket(ticket: string) {
    return req<UserSessionProfile & { token: string; expiresInSec: number }>('/v1/ops/auth/integration-login', {
      method: 'POST',
      body: JSON.stringify({ ticket }),
    })
  },
  integrationLoginByApp(appKey: string, appSecret: string, operatorName = '', roleCode = '') {
    return req<UserSessionProfile & { token: string; expiresInSec: number }>('/v1/ops/auth/integration-login', {
      method: 'POST',
      body: JSON.stringify({ appKey, appSecret, operatorName, roleCode }),
    })
  },
  listIntegrations() {
    return req<IntegratedAppItem[]>('/v1/ops/integrations')
  },
  createIntegration(payload: {
    appKey?: string
    appName: string
    allowedRoles: string
    allowedNamespaces: string
    allowedOrigins: string
    remark?: string
    bidirectionalEnabled?: boolean
    gatewayBaseUrl?: string
    gatewayRoutePrefix?: string
    gatewayAppId?: string
    gatewayAppKey?: string
  }) {
    return req<{ app: IntegratedAppItem; appSecret: string }>('/v1/ops/integrations', {
      method: 'POST',
      body: JSON.stringify(payload),
    })
  },
  updateIntegration(
    id: number,
    payload: {
      appName?: string
      allowedRoles?: string
      allowedNamespaces?: string
      allowedOrigins?: string
      status?: number
      remark?: string
      bidirectionalEnabled?: boolean
      gatewayBaseUrl?: string
      gatewayRoutePrefix?: string
      gatewayAppId?: string
      gatewayAppKey?: string
    }
  ) {
    return req<IntegratedAppItem>(`/v1/ops/integrations/${id}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    })
  },
  testIntegrationGateway(id: number) {
    return req<{ ok: boolean; statusCode: number; latencyMs: number; probeUrl: string; gatewayAppId: string; message: string }>(
      `/v1/ops/integrations/${id}/test-gateway`,
      { method: 'POST' }
    )
  },
  rotateIntegrationSecret(id: number) {
    return req<{ app: IntegratedAppItem; appSecret: string }>(`/v1/ops/integrations/${id}/rotate-secret`, {
      method: 'POST',
    })
  },
  deleteIntegration(id: number) {
    return req<{ deleted: boolean }>(`/v1/ops/integrations/${id}`, { method: 'DELETE' })
  },
  me() {
    return req<UserSessionProfile>('/v1/ops/auth/me')
  },
  changePassword(oldPassword: string, newPassword: string) {
    return req<{ token: string; pwdResetRequired: boolean }>('/v1/ops/auth/change-password', {
      method: 'POST',
      body: JSON.stringify({ oldPassword, newPassword }),
    })
  },
  logout() {
    return req<{ loggedOut: boolean }>('/v1/ops/auth/logout', { method: 'POST' })
  },
  overview() {
    return req<OverviewMetrics>('/v1/ops/overview')
  },
  listNamespaces() {
    return req<NamespaceItem[]>('/v1/ops/namespaces')
  },
  createNamespace(payload: { namespaceId: string; namespaceName: string; description: string }) {
    return req<NamespaceItem>('/v1/ops/namespaces', { method: 'POST', body: JSON.stringify(payload) })
  },
  deleteNamespace(namespaceId: string) {
    return req<{ deleted: boolean }>(`/v1/ops/namespaces?namespaceId=${encodeURIComponent(namespaceId)}`, { method: 'DELETE' })
  },
  listServices(namespaceId: string, keyword: string) {
    const q = new URLSearchParams()
    if (namespaceId) q.set('namespaceId', namespaceId)
    if (keyword) q.set('keyword', keyword)
    return req<ServiceSummary[]>(`/v1/ops/services?${q.toString()}`)
  },
  listInstances(namespaceId: string, groupName: string, serviceName: string) {
    const q = new URLSearchParams({ namespaceId, groupName, serviceName })
    return req<ServiceSnapshot>(`/v1/ops/services/instances?${q.toString()}`)
  },
  governInstance(payload: {
    namespaceId: string; groupName: string; serviceName: string; instanceId: string; enabled?: boolean; weight?: number; metadata?: Record<string, string>
  }) {
    return req<InstanceItem>('/v1/ops/services/instances/govern', { method: 'PUT', body: JSON.stringify(payload) })
  },
  batchGovernInstances(payload: {
    namespaceId: string; groupName: string; serviceName: string; instanceIds: string[]; enabled?: boolean; weight?: number
  }) {
    return req<{ updated: number }>('/v1/ops/services/instances/batch-govern', { method: 'POST', body: JSON.stringify(payload) })
  },
  evictInstance(namespaceId: string, groupName: string, serviceName: string, instanceId: string) {
    const q = new URLSearchParams({ namespaceId, groupName, serviceName, instanceId })
    return req<{ evicted: boolean }>(`/v1/ops/services/instances?${q.toString()}`, { method: 'DELETE' })
  },
  updateProtectThreshold(payload: { namespaceId: string; groupName: string; serviceName: string; threshold: number }) {
    return req<{ serviceName: string; threshold: number }>('/v1/ops/services/protect-threshold', { method: 'POST', body: JSON.stringify(payload) })
  },
  listConfigs(namespaceId: string, groupName: string, keyword: string, maskSensitive = true) {
    const q = new URLSearchParams({ maskSensitive: String(maskSensitive) })
    if (namespaceId) q.set('namespaceId', namespaceId)
    if (groupName) q.set('groupName', groupName)
    if (keyword) q.set('keyword', keyword)
    return req<ConfigItem[]>(`/v1/ops/configs?${q.toString()}`)
  },
  getConfigDetail(namespaceId: string, groupName: string, dataId: string, maskSensitive = false) {
    const q = new URLSearchParams({ namespaceId, groupName, dataId, maskSensitive: String(maskSensitive) })
    return req<ConfigItem>(`/v1/ops/configs/detail?${q.toString()}`)
  },
  publishConfig(payload: {
    namespaceId: string; groupName: string; dataId: string; content: string; contentType: string; description: string; changeSummary: string; encrypted?: boolean
  }) {
    return req<ConfigItem>('/v1/ops/configs/publish', { method: 'POST', body: JSON.stringify(payload) })
  },
  deleteConfig(namespaceId: string, groupName: string, dataId: string) {
    const q = new URLSearchParams({ namespaceId, groupName, dataId })
    return req<{ deleted: boolean }>(`/v1/ops/configs?${q.toString()}`, { method: 'DELETE' })
  },
  listConfigHistory(namespaceId: string, groupName: string, dataId: string) {
    const q = new URLSearchParams({ namespaceId, groupName, dataId, limit: '30' })
    return req<ConfigHistory[]>(`/v1/ops/configs/history?${q.toString()}`)
  },
  rollbackConfig(payload: { namespaceId: string; groupName: string; dataId: string; targetRevision: number }) {
    return req<ConfigItem>('/v1/ops/configs/rollback', { method: 'POST', body: JSON.stringify(payload) })
  },
  batchImportConfigs(items: Array<{ namespaceId: string; groupName: string; dataId: string; content: string; encrypted?: boolean }>) {
    return req<{ imported: number }>('/v1/ops/configs/batch-import', { method: 'POST', body: JSON.stringify(items) })
  },
  cloneConfigs(payload: {
    targetNamespaceId: string
    targetGroupName?: string
    policy: 'SKIP' | 'OVERWRITE'
    encrypted?: boolean | null
    items: Array<{ namespaceId: string; groupName: string; dataId: string }>
  }) {
    return req<{ cloned: number; skipped: number }>('/v1/ops/configs/clone', { method: 'POST', body: JSON.stringify(payload) })
  },
  batchDeleteConfigs(items: Array<{ namespaceId: string; groupName: string; dataId: string }>) {
    return req<{ deleted: number }>('/v1/ops/configs/batch-delete', { method: 'POST', body: JSON.stringify(items) })
  },
  // 前端微应用与独立端纳管
  listFrontendApps(namespaceId: string, appType: string, keyword: string) {
    const q = new URLSearchParams()
    if (namespaceId) q.set('namespaceId', namespaceId)
    if (appType) q.set('appType', appType)
    if (keyword) q.set('keyword', keyword)
    return req<FrontendAppItem[]>(`/v1/ops/frontend/apps?${q.toString()}`)
  },
  upsertFrontendApp(payload: Partial<FrontendAppItem>) {
    return req<FrontendAppItem>('/v1/ops/frontend/apps', { method: 'POST', body: JSON.stringify(payload) })
  },
  toggleFrontendApp(namespaceId: string, appCode: string, enabled: boolean) {
    return req<FrontendAppItem>('/v1/ops/frontend/apps/toggle', { method: 'PUT', body: JSON.stringify({ namespaceId, appCode, enabled }) })
  },
  probeFrontendApp(namespaceId: string, appCode: string) {
    return req<FrontendAppItem>('/v1/ops/frontend/apps/probe', { method: 'POST', body: JSON.stringify({ namespaceId, appCode }) })
  },
  probeAllFrontendApps(namespaceId = '') {
    const q = namespaceId ? `?namespaceId=${encodeURIComponent(namespaceId)}` : ''
    return req<{ checked: number; healthy: number }>(`/v1/ops/frontend/apps/probe-all${q}`, { method: 'POST' })
  },
  seedDwlFrontendApps(namespaceId = 'prod') {
    return req<{ seeded: number }>(`/v1/ops/frontend/apps/seed-dwl?namespaceId=${encodeURIComponent(namespaceId)}`, { method: 'POST' })
  },
  previewFrontendManifest(namespaceId: string, appType: string, tenantCode: string) {
    const q = new URLSearchParams({ namespaceId: namespaceId || 'prod' })
    if (appType) q.set('appType', appType)
    if (tenantCode) q.set('tenantCode', tenantCode)
    return req<Array<Record<string, any>>>(`/v1/ops/frontend/manifest?${q.toString()}`)
  },
  deleteFrontendApp(namespaceId: string, appCode: string) {
    const q = new URLSearchParams({ namespaceId, appCode })
    return req<{ deleted: boolean }>(`/v1/ops/frontend/apps?${q.toString()}`, { method: 'DELETE' })
  },
  // 用户与 RBAC 权限管理 + 安全审计
  listUsers() {
    return req<RegistryUserItem[]>('/v1/ops/users')
  },
  createUser(payload: { username: string; displayName: string; password: string; roleCode: string; allowedNamespaces: string; pwdResetRequired: boolean }) {
    return req<RegistryUserItem>('/v1/ops/users', { method: 'POST', body: JSON.stringify(payload) })
  },
  updateUser(id: number, payload: { displayName?: string; roleCode?: string; allowedNamespaces?: string; status?: number }) {
    return req<RegistryUserItem>(`/v1/ops/users/${id}`, { method: 'PUT', body: JSON.stringify(payload) })
  },
  resetUserPassword(id: number, newPassword: string, pwdResetRequired: boolean) {
    return req<{ reset: boolean }>(`/v1/ops/users/${id}/reset-password`, { method: 'POST', body: JSON.stringify({ newPassword, pwdResetRequired }) })
  },
  revokeUserSessions(id: number) {
    return req<{ revoked: boolean }>(`/v1/ops/users/${id}/revoke`, { method: 'POST' })
  },
  deleteUser(id: number) {
    return req<{ deleted: boolean }>(`/v1/ops/users/${id}`, { method: 'DELETE' })
  },
  listAudit(category = '', riskLevel = '', operator = '') {
    const q = new URLSearchParams({ limit: '100' })
    if (category) q.set('category', category)
    if (riskLevel) q.set('riskLevel', riskLevel)
    if (operator) q.set('operator', operator)
    return req<AuditLogItem[]>(`/v1/ops/audit?${q.toString()}`)
  },
  securitySummary() {
    return req<SecuritySummary>('/v1/ops/security/summary')
  },
}
