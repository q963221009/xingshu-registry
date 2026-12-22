import { ElMessage } from 'element-plus'

export interface DiffLine {
  kind: 'same' | 'add' | 'del'
  oldNo: number | null
  newNo: number | null
  text: string
}

export interface DiffResult {
  lines: DiffLine[]
  added: number
  removed: number
  unchanged: number
}

/**
 * 基于 LCS（最长公共子序列）的行级 Diff 算法。
 * 对超大文本（> 1800 行）自动退化为窗口对齐，保证主线程 60fps 不卡顿。
 */
export function computeLcsDiff(oldText: string, newText: string): DiffResult {
  const a = (oldText || '').split(/\r?\n/)
  const b = (newText || '').split(/\r?\n/)
  const n = a.length
  const m = b.length

  if (n * m > 2_500_000) {
    const lines: DiffLine[] = []
    let added = 0
    let removed = 0
    let unchanged = 0
    const max = Math.max(n, m)
    for (let i = 0; i < max; i++) {
      if (a[i] === b[i]) {
        lines.push({ kind: 'same', oldNo: i + 1, newNo: i + 1, text: a[i] ?? '' })
        unchanged++
      } else {
        if (i < n) {
          lines.push({ kind: 'del', oldNo: i + 1, newNo: null, text: a[i] })
          removed++
        }
        if (i < m) {
          lines.push({ kind: 'add', oldNo: null, newNo: i + 1, text: b[i] })
          added++
        }
      }
    }
    return { lines, added, removed, unchanged }
  }

  // 前后公共行裁剪，极大降低 DP 矩阵体积
  let start = 0
  while (start < n && start < m && a[start] === b[start]) start++
  let endA = n - 1
  let endB = m - 1
  while (endA >= start && endB >= start && a[endA] === b[endB]) {
    endA--
    endB--
  }

  const lines: DiffLine[] = []
  let added = 0
  let removed = 0
  let unchanged = 0

  for (let i = 0; i < start; i++) {
    lines.push({ kind: 'same', oldNo: i + 1, newNo: i + 1, text: a[i] })
    unchanged++
  }

  const lenA = Math.max(0, endA - start + 1)
  const lenB = Math.max(0, endB - start + 1)
  const dp: Uint32Array[] = Array.from({ length: lenA + 1 }, () => new Uint32Array(lenB + 1))

  for (let i = lenA - 1; i >= 0; i--) {
    for (let j = lenB - 1; j >= 0; j--) {
      if (a[start + i] === b[start + j]) {
        dp[i][j] = dp[i + 1][j + 1] + 1
      } else {
        dp[i][j] = dp[i + 1][j] >= dp[i][j + 1] ? dp[i + 1][j] : dp[i][j + 1]
      }
    }
  }

  let i = 0
  let j = 0
  while (i < lenA && j < lenB) {
    if (a[start + i] === b[start + j]) {
      lines.push({ kind: 'same', oldNo: start + i + 1, newNo: start + j + 1, text: a[start + i] })
      unchanged++
      i++
      j++
    } else if (dp[i + 1][j] >= dp[i][j + 1]) {
      lines.push({ kind: 'del', oldNo: start + i + 1, newNo: null, text: a[start + i] })
      removed++
      i++
    } else {
      lines.push({ kind: 'add', oldNo: null, newNo: start + j + 1, text: b[start + j] })
      added++
      j++
    }
  }
  while (i < lenA) {
    lines.push({ kind: 'del', oldNo: start + i + 1, newNo: null, text: a[start + i] })
    removed++
    i++
  }
  while (j < lenB) {
    lines.push({ kind: 'add', oldNo: null, newNo: start + j + 1, text: b[start + j] })
    added++
    j++
  }

  for (let k = endA + 1, kb = endB + 1; k < n && kb < m; k++, kb++) {
    lines.push({ kind: 'same', oldNo: k + 1, newNo: kb + 1, text: a[k] })
    unchanged++
  }

  return { lines, added, removed, unchanged }
}

export interface SyntaxCheckResult {
  ok: boolean
  level: 'ok' | 'warn' | 'error'
  message: string
  line?: number
}

export function validateConfigSyntax(content: string, contentType: string): SyntaxCheckResult {
  const type = (contentType || 'yaml').toLowerCase()
  const raw = content || ''
  if (!raw.trim()) {
    return { ok: true, level: 'warn', message: '配置内容为空' }
  }
  if (type === 'json') {
    try {
      JSON.parse(raw)
      return { ok: true, level: 'ok', message: 'JSON 语法校验通过' }
    } catch (e: any) {
      return { ok: false, level: 'error', message: `JSON 语法错误：${e?.message || '解析失败'}` }
    }
  }
  if (type === 'yaml' || type === 'yml') {
    const lines = raw.split(/\r?\n/)
    for (let idx = 0; idx < lines.length; idx++) {
      const line = lines[idx]
      const trimmed = line.trim()
      if (!trimmed || trimmed.startsWith('#') || trimmed === '---' || trimmed === '...') continue
      if (/^\s*\t/.test(line)) {
        return {
          ok: false,
          level: 'error',
          line: idx + 1,
          message: `第 ${idx + 1} 行包含非法 Tab 缩进（YAML 必须使用空格缩进）`,
        }
      }
      // 检测顶层未闭合引号（排除行尾注释）
      const noComment = trimmed.replace(/\s+#.*$/, '')
      const sq = (noComment.match(/'/g) || []).length
      const dq = (noComment.match(/"/g) || []).length
      if (sq % 2 !== 0 && !noComment.includes('"')) {
        return { ok: false, level: 'warn', line: idx + 1, message: `第 ${idx + 1} 行可能存在未闭合的单引号` }
      }
      if (dq % 2 !== 0 && !noComment.includes("'")) {
        return { ok: false, level: 'warn', line: idx + 1, message: `第 ${idx + 1} 行可能存在未闭合的双引号` }
      }
    }
    return { ok: true, level: 'ok', message: `YAML 基础语法校验通过（${lines.length} 行）` }
  }
  if (type === 'properties') {
    const lines = raw.split(/\r?\n/)
    const seen = new Map<string, number>()
    for (let idx = 0; idx < lines.length; idx++) {
      const t = lines[idx].trim()
      if (!t || t.startsWith('#') || t.startsWith('!')) continue
      const sep = t.search(/[=:]/)
      if (sep <= 0) {
        return { ok: false, level: 'warn', line: idx + 1, message: `第 ${idx + 1} 行缺少键值分隔符 = 或 :` }
      }
      const key = t.slice(0, sep).trim()
      if (seen.has(key)) {
        return { ok: true, level: 'warn', line: idx + 1, message: `第 ${idx + 1} 行存在重复键 "${key}"（首次位于第 ${seen.get(key)} 行）` }
      }
      seen.set(key, idx + 1)
    }
    return { ok: true, level: 'ok', message: `Properties 校验通过（${seen.size} 项键值）` }
  }
  return { ok: true, level: 'ok', message: `纯文本（${raw.split(/\r?\n/).length} 行）` }
}

export async function copyText(text: string, label = '已复制到剪贴板') {
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    ElMessage.success(label)
  } catch {
    ElMessage.warning('当前浏览器环境不支持自动复制，请手动选择复制')
  }
}

export function downloadFile(filename: string, content: string, mime = 'application/json;charset=utf-8') {
  const blob = new Blob([content], { type: mime })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

export function downloadCsv(filename: string, headers: string[], rows: Array<Array<string | number | null | undefined>>) {
  const esc = (v: any) => {
    const s = v == null ? '' : String(v)
    return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
  }
  const body = [headers.map(esc).join(','), ...rows.map((r) => r.map(esc).join(','))].join('\r\n')
  downloadFile(filename, '\uFEFF' + body, 'text/csv;charset=utf-8')
}

export function formatRelativeMs(tsMs?: number): string {
  if (!tsMs || tsMs <= 0) return '-'
  const diff = Math.max(0, Date.now() - tsMs)
  if (diff < 1000) return '刚刚'
  if (diff < 60_000) return `${Math.floor(diff / 1000)} 秒前`
  if (diff < 3_600_000) return `${Math.floor(diff / 60_000)} 分钟前`
  if (diff < 86_400_000) return `${Math.floor(diff / 3_600_000)} 小时前`
  return `${Math.floor(diff / 86_400_000)} 天前`
}

export function formatTimeStr(raw?: string): string {
  if (!raw) return '-'
  return raw.replace('T', ' ').slice(0, 19)
}

export function scorePassword(pwd: string): { score: number; label: string; color: string; valid: boolean } {
  const p = pwd || ''
  if (!p) return { score: 0, label: '未输入', color: '#cbd5e1', valid: false }
  let kinds = 0
  if (/[A-Z]/.test(p)) kinds++
  if (/[a-z]/.test(p)) kinds++
  if (/[0-9]/.test(p)) kinds++
  if (/[^A-Za-z0-9]/.test(p)) kinds++
  const valid = p.length >= 8 && kinds >= 3
  if (p.length < 8 || kinds < 2) return { score: 25, label: '弱（需 ≥8 位且含 3 类字符）', color: '#dc2626', valid: false }
  if (kinds < 3) return { score: 50, label: '中（缺少字符类别）', color: '#d97706', valid: false }
  if (p.length >= 12 && kinds === 4) return { score: 100, label: '极强（符合企业合规要求）', color: '#059669', valid: true }
  return { score: 78, label: '强（符合合规要求）', color: '#2b45c5', valid: true }
}

export function generateStrongPassword(len = 14): string {
  const sets = [
    'ABCDEFGHJKLMNPQRSTUVWXYZ',
    'abcdefghijkmnopqrstuvwxyz',
    '23456789',
    '!@#$%&*_-+=',
  ]
  const all = sets.join('')
  const buf = new Uint32Array(len)
  crypto.getRandomValues(buf)
  const chars: string[] = sets.map((s, idx) => s[buf[idx] % s.length])
  for (let i = sets.length; i < len; i++) {
    chars.push(all[buf[i] % all.length])
  }
  // Fisher-Yates shuffle
  const shuf = new Uint32Array(len)
  crypto.getRandomValues(shuf)
  for (let i = len - 1; i > 0; i--) {
    const j = shuf[i] % (i + 1)
    const tmp = chars[i]
    chars[i] = chars[j]
    chars[j] = tmp
  }
  return chars.join('')
}
