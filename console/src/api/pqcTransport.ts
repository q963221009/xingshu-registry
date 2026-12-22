/**
 * 平台同源 NIST 后量子双向报文传输隧道客户端（逐比特对齐 RegistryPqcTransportService）：
 * - NIST FIPS 204 ML-DSA-65 强制验签 KEM 公钥背书与会话签章（禁止静默降级明文）
 * - NIST FIPS 203 ML-KEM-768 密钥封装建立量子会话
 * - RFC 5869 HKDF-SHA3-256 逐次请求/响应方向隔离派生 + WebCrypto AES-256-GCM 双向密文传输
 */
import { ml_kem768 } from '@noble/post-quantum/ml-kem.js'
import { ml_dsa65 } from '@noble/post-quantum/ml-dsa.js'
import { sha3_256 } from '@noble/hashes/sha3.js'
import { hkdf } from '@noble/hashes/hkdf.js'

export interface PqcSessionState {
  sid: string
  kemKid: string
  dsaKid: string
  sharedSecret: Uint8Array
  expireAt: number
}

const enc = new TextEncoder()
const dec = new TextDecoder()

export interface GatewayBridgeConfig {
  apiBase: string
  appId: string
  appKey: string
}

let activeSession: PqcSessionState | null = null
let handshakePromise: Promise<PqcSessionState> | null = null
/** 仅在平台集成嵌入模式 (?embed=1) 下由宿主经 postMessage 内存注入，绝不持久化；独立访问保持 null 直连星枢 */
let gatewayBridge: GatewayBridgeConfig | null = null

export function setGatewayBridge(cfg: GatewayBridgeConfig | null) {
  const nextBase = cfg?.apiBase ? cfg.apiBase.replace(/\/+$/, '') : ''
  const changed = (gatewayBridge?.apiBase || '') !== nextBase || (gatewayBridge?.appId || '') !== (cfg?.appId || '')
  gatewayBridge = cfg && nextBase && cfg.appId && cfg.appKey ? { apiBase: nextBase, appId: cfg.appId, appKey: cfg.appKey } : null
  if (changed) {
    activeSession = null
  }
}

export function getGatewayBridge(): GatewayBridgeConfig | null {
  return gatewayBridge
}

export function resolveOpsUrl(path: string): string {
  if (!gatewayBridge) return path
  return `${gatewayBridge.apiBase}${path.startsWith('/') ? path : '/' + path}`
}

export function gatewayAuthHeaders(): Record<string, string> {
  if (!gatewayBridge) return {}
  return {
    'X-App-Id': gatewayBridge.appId,
    'X-App-Key': gatewayBridge.appKey,
  }
}

function toB64(bytes: Uint8Array): string {
  let bin = ''
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i])
  return btoa(bin)
}

function fromB64(b64: string): Uint8Array {
  const bin = atob(b64)
  const out = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i)
  return out
}

export function getPqcSessionSummary(): { active: boolean; kemKid: string; dsaKid: string; sid: string } {
  if (!activeSession) return { active: false, kemKid: '', dsaKid: '', sid: '' }
  return {
    active: true,
    kemKid: activeSession.kemKid,
    dsaKid: activeSession.dsaKid,
    sid: activeSession.sid,
  }
}

export function invalidatePqcSession() {
  activeSession = null
}

export async function ensurePqcSession(): Promise<PqcSessionState> {
  if (activeSession && Date.now() < activeSession.expireAt - 90_000) {
    return activeSession
  }
  if (handshakePromise) return handshakePromise

  handshakePromise = (async () => {
    // 1. 拉取服务端双公钥并用 ML-DSA-65 强制验签 KEM 公钥背书（集成模式自动经 dwl-gateway 转发并附带网关 AppId/AppKey）
    const pubRes = await fetch(resolveOpsUrl('/v1/ops/pqc/public-key'), {
      headers: gatewayAuthHeaders(),
    })
    const pubJson = await pubRes.json()
    if (!pubRes.ok || pubJson?.code !== 200 || !pubJson?.data) {
      throw new Error(pubJson?.msg || pubJson?.message || '拉取服务端抗量子公钥失败')
    }
    const b = pubJson.data
    const kemPub = fromB64(b.kemPublicKeyBase64)
    const dsaPub = fromB64(b.dsaPublicKeyBase64)
    const endorseSig = fromB64(b.endorsementSigBase64)
    const endorseMsg = enc.encode(`dwl-reg-kem-endorse|${b.kemKid}|${b.kemPublicKeyBase64}`)
    const endorseOk = ml_dsa65.verify(endorseSig, endorseMsg, dsaPub)
    if (!endorseOk) {
      throw new Error('安全阻断：ML-DSA-65 公钥背书验签失败，疑似中间人替换公钥')
    }

    // 2. ML-KEM-768 封装 32B 量子共享秘密并握手
    const { cipherText, sharedSecret } = ml_kem768.encapsulate(kemPub)
    const sessRes = await fetch(resolveOpsUrl('/v1/ops/pqc/session'), {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', ...gatewayAuthHeaders() },
      body: JSON.stringify({ kemCt: toB64(cipherText) }),
    })
    const sessJson = await sessRes.json()
    if (!sessRes.ok || sessJson?.code !== 200 || !sessJson?.data) {
      throw new Error(sessJson?.message || '后量子传输会话握手失败')
    }
    const s = sessJson.data
    const sessSig = fromB64(s.signature)
    const sessMsg = enc.encode(`dwl-reg-session|${s.sid}|${s.kemKid}|${s.expireAt}`)
    const sessOk = ml_dsa65.verify(sessSig, sessMsg, dsaPub)
    if (!sessOk) {
      throw new Error('安全阻断：ML-DSA-65 会话签章验签失败')
    }

    activeSession = {
      sid: s.sid,
      kemKid: s.kemKid,
      dsaKid: s.dsaKid,
      sharedSecret,
      expireAt: Number(s.expireAt),
    }
    return activeSession
  })().finally(() => {
    handshakePromise = null
  })

  return handshakePromise
}

export async function encryptPqcRequestBody(
  session: PqcSessionState,
  plainJson: string
): Promise<{ body: string; headers: Record<string, string> }> {
  const nonce = crypto.getRandomValues(new Uint8Array(12))
  const keyBytes = hkdf(sha3_256, session.sharedSecret, nonce, enc.encode(`dwl-reg-req|${session.sid}`), 32)
  const aesKey = await crypto.subtle.importKey('raw', keyBytes as BufferSource, { name: 'AES-GCM' }, false, ['encrypt'])
  const ctBuf = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv: nonce, additionalData: enc.encode(`req|${session.sid}`) },
    aesKey,
    enc.encode(plainJson)
  )
  const envelope = {
    v: 'pqc-v1',
    mode: 'quantum-session',
    alg: 'ML-KEM-768+AES-256-GCM',
    sid: session.sid,
    kid: session.kemKid,
    nonce: toB64(nonce),
    ciphertext: toB64(new Uint8Array(ctBuf)),
  }
  return {
    body: JSON.stringify(envelope),
    headers: {
      'X-Pqc-Sid': session.sid,
      'X-Message-Encrypt': 'pqc-v1',
      'X-Pqc-Accept': 'pqc-v1',
    },
  }
}

export async function decryptPqcResponseBody(session: PqcSessionState, envelope: any): Promise<any> {
  if (!envelope || envelope.v !== 'pqc-v1' || !envelope.nonce || !envelope.ciphertext) {
    return envelope
  }
  const nonce = fromB64(envelope.nonce)
  const ct = fromB64(envelope.ciphertext)
  const keyBytes = hkdf(sha3_256, session.sharedSecret, nonce, enc.encode(`dwl-reg-resp|${session.sid}`), 32)
  const aesKey = await crypto.subtle.importKey('raw', keyBytes as BufferSource, { name: 'AES-GCM' }, false, ['decrypt'])
  const plainBuf = await crypto.subtle.decrypt(
    { name: 'AES-GCM', iv: nonce as BufferSource, additionalData: enc.encode(`resp|${session.sid}`) },
    aesKey,
    ct as BufferSource
  )
  return JSON.parse(dec.decode(plainBuf))
}
