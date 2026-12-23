import { parseAllDocuments } from 'yaml'

export type ConfigFormat = 'yaml' | 'properties' | 'json' | 'xml' | 'toml' | 'ini' | 'html' | 'text'

export interface ConfigFormatOption {
  value: ConfigFormat
  label: string
  badge: string
  ext: string
  tone: 'blue' | 'green' | 'amber' | 'violet' | 'cyan' | 'neutral'
  sample: string
}

export interface EditorDiagnostic {
  from: number
  to: number
  line: number
  severity: 'error' | 'warning'
  message: string
}

export const CONFIG_FORMAT_OPTIONS: ConfigFormatOption[] = [
  {
    value: 'yaml',
    label: 'YAML (.yml / .yaml)',
    badge: 'YAML',
    ext: '.yml',
    tone: 'blue',
    sample: `server:\n  port: 9200\nspring:\n  application:\n    name: dwl-demo\nlogging:\n  level:\n    root: INFO\n`,
  },
  {
    value: 'properties',
    label: 'Properties (.properties / .env)',
    badge: 'PROP',
    ext: '.properties',
    tone: 'green',
    sample: `# 应用基础参数\nserver.port=9200\nspring.application.name=dwl-demo\nfeature.canary.enabled=true\n`,
  },
  {
    value: 'json',
    label: 'JSON (.json)',
    badge: 'JSON',
    ext: '.json',
    tone: 'amber',
    sample: `{\n  "service": "dwl-demo",\n  "timeoutMs": 3000,\n  "retry": {\n    "enabled": true,\n    "maxAttempts": 2\n  }\n}\n`,
  },
  {
    value: 'xml',
    label: 'XML (.xml)',
    badge: 'XML',
    ext: '.xml',
    tone: 'violet',
    sample: `<?xml version="1.0" encoding="UTF-8"?>\n<configuration>\n  <service name="dwl-demo">\n    <timeoutMs>3000</timeoutMs>\n  </service>\n</configuration>\n`,
  },
  {
    value: 'toml',
    label: 'TOML (.toml)',
    badge: 'TOML',
    ext: '.toml',
    tone: 'cyan',
    sample: `[server]\nhost = "0.0.0.0"\nport = 9200\n\n[feature]\nenabled = true\ntags = ["stable", "prod"]\n`,
  },
  {
    value: 'ini',
    label: 'INI (.ini)',
    badge: 'INI',
    ext: '.ini',
    tone: 'cyan',
    sample: `; 服务基础配置\n[server]\nhost = 0.0.0.0\nport = 9200\n\n[log]\nlevel = info\n`,
  },
  {
    value: 'html',
    label: 'HTML (.html)',
    badge: 'HTML',
    ext: '.html',
    tone: 'amber',
    sample: `<!DOCTYPE html>\n<html lang="zh-CN">\n<head>\n  <meta charset="UTF-8">\n  <title>维护公告</title>\n</head>\n<body>\n  <h1>系统维护中</h1>\n  <p>预计 10 分钟后恢复服务。</p>\n</body>\n</html>\n`,
  },
  {
    value: 'text',
    label: '纯文本 (.txt)',
    badge: 'TEXT',
    ext: '.txt',
    tone: 'neutral',
    sample: `# 在此输入纯文本配置或模板内容\n`,
  },
]

const FORMAT_MAP = new Map<ConfigFormat, ConfigFormatOption>(
  CONFIG_FORMAT_OPTIONS.map((o) => [o.value, o])
)

export function getConfigFormatMeta(raw?: string): ConfigFormatOption {
  const norm = normalizeConfigFormat(raw)
  return FORMAT_MAP.get(norm) || CONFIG_FORMAT_OPTIONS[0]
}

export function normalizeConfigFormat(raw?: string): ConfigFormat {
  const lower = String(raw || '').trim().toLowerCase()
  switch (lower) {
    case 'yml':
    case 'yaml':
      return 'yaml'
    case 'json':
      return 'json'
    case 'properties':
    case 'prop':
    case 'env':
    case 'conf':
    case 'cfg':
      return 'properties'
    case 'xml':
    case 'xsd':
    case 'xsl':
    case 'pom':
      return 'xml'
    case 'toml':
      return 'toml'
    case 'ini':
    case 'cnf':
      return 'ini'
    case 'html':
    case 'htm':
      return 'html'
    case 'text':
    case 'txt':
    case 'md':
    case 'sh':
    case 'sql':
      return 'text'
    default:
      return 'yaml'
  }
}

export function inferFormatFromDataId(dataId: string): ConfigFormat | null {
  const lower = String(dataId || '').trim().toLowerCase()
  if (!lower) return null
  if (lower.endsWith('.yml') || lower.endsWith('.yaml')) return 'yaml'
  if (lower.endsWith('.json')) return 'json'
  if (lower.endsWith('.properties') || lower.endsWith('.env') || lower.endsWith('.conf') || lower.endsWith('.cfg')) return 'properties'
  if (lower.endsWith('.xml') || lower.endsWith('.xsd') || lower.endsWith('.xsl') || lower.endsWith('.pom')) return 'xml'
  if (lower.endsWith('.toml')) return 'toml'
  if (lower.endsWith('.ini') || lower.endsWith('.cnf')) return 'ini'
  if (lower.endsWith('.html') || lower.endsWith('.htm')) return 'html'
  if (lower.endsWith('.txt') || lower.endsWith('.text') || lower.endsWith('.md') || lower.endsWith('.sh') || lower.endsWith('.sql')) return 'text'
  return null
}

function lineRange(content: string, lineNo: number): { from: number; to: number } {
  if (!content) return { from: 0, to: 0 }
  const lines = content.split('\n')
  const idx = Math.max(0, Math.min(lines.length - 1, lineNo - 1))
  let from = 0
  for (let i = 0; i < idx; i++) from += lines[i].length + 1
  const to = Math.min(content.length, from + Math.max(1, lines[idx].length))
  return { from, to }
}

function stripInlineHash(s: string): string {
  let inSingle = false
  let inDouble = false
  let esc = false
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (esc) { esc = false; continue }
    if (ch === '\\' && inDouble) { esc = true; continue }
    if (ch === '"' && !inSingle) inDouble = !inDouble
    else if (ch === '\'' && !inDouble) inSingle = !inSingle
    else if (ch === '#' && !inSingle && !inDouble) return s.slice(0, i)
  }
  return s
}

function findUnquotedChar(s: string, target: string): number {
  let inSingle = false
  let inDouble = false
  let esc = false
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (esc) { esc = false; continue }
    if (ch === '\\' && inDouble) { esc = true; continue }
    if (ch === '"' && !inSingle) inDouble = !inDouble
    else if (ch === '\'' && !inDouble) inSingle = !inSingle
    else if (ch === target && !inSingle && !inDouble) return i
  }
  return -1
}

function hasUnclosedQuote(s: string): boolean {
  let inSingle = false
  let inDouble = false
  let esc = false
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (esc) { esc = false; continue }
    if (ch === '\\' && inDouble) { esc = true; continue }
    if (ch === '"' && !inSingle) inDouble = !inDouble
    else if (ch === '\'' && !inDouble) inSingle = !inSingle
  }
  return inSingle || inDouble
}

function bracketDelta(s: string): number {
  let inSingle = false
  let inDouble = false
  let esc = false
  let delta = 0
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (esc) { esc = false; continue }
    if (ch === '\\' && inDouble) { esc = true; continue }
    if (ch === '"' && !inSingle) inDouble = !inDouble
    else if (ch === '\'' && !inDouble) inSingle = !inSingle
    else if (!inSingle && !inDouble) {
      if (ch === '[') delta++
      else if (ch === ']') delta--
    }
  }
  return delta
}

const HTML_VOID_TAGS = new Set([
  'area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input',
  'link', 'meta', 'param', 'source', 'track', 'wbr',
])

export function lintConfigSyntax(content: string, format: ConfigFormat): EditorDiagnostic[] {
  const text = content || ''
  if (!text.trim() || format === 'text') return []

  const out: EditorDiagnostic[] = []

  if (format === 'yaml') {
    const docs = parseAllDocuments(text, { uniqueKeys: true })
    for (const doc of docs) {
      for (const err of doc.errors || []) {
        const line = err.linePos?.[0]?.line || 1
        const r = lineRange(text, line)
        out.push({
          from: typeof err.pos?.[0] === 'number' ? Math.max(0, Math.min(text.length, err.pos[0])) : r.from,
          to: typeof err.pos?.[1] === 'number' ? Math.max(0, Math.min(text.length, Math.max(err.pos[1], (err.pos[0] || 0) + 1))) : r.to,
          line,
          severity: 'error',
          message: err.message.split('\n')[0] || 'YAML 语法错误',
        })
      }
      for (const warn of doc.warnings || []) {
        const line = warn.linePos?.[0]?.line || 1
        const r = lineRange(text, line)
        out.push({ from: r.from, to: r.to, line, severity: 'warning', message: warn.message.split('\n')[0] || 'YAML 警告' })
      }
    }
    return out
  }

  if (format === 'json') {
    try {
      JSON.parse(text)
    } catch (e: any) {
      const msg = String(e?.message || 'JSON 语法错误')
      const posMatch = msg.match(/position\s+(\d+)/i)
      const lineMatch = msg.match(/line\s+(\d+)/i)
      let line = 1
      let from = 0
      let to = Math.min(text.length, 1)
      if (lineMatch) {
        line = Math.max(1, Number(lineMatch[1]))
        ;({ from, to } = lineRange(text, line))
      } else if (posMatch) {
        const pos = Math.max(0, Math.min(text.length, Number(posMatch[1])))
        line = text.slice(0, pos).split('\n').length
        from = pos
        to = Math.min(text.length, pos + 1)
      }
      out.push({ from, to, line, severity: 'error', message: msg })
    }
    return out
  }

  if (format === 'xml') {
    if (typeof DOMParser !== 'undefined') {
      const doc = new DOMParser().parseFromString(text, 'application/xml')
      const errNode = doc.querySelector('parsererror')
      if (errNode) {
        const errText = (errNode.textContent || 'XML 语法错误').trim()
        const m = errText.match(/line\s+(\d+)/i)
        const line = m ? Math.max(1, Number(m[1])) : 1
        const r = lineRange(text, line)
        out.push({ from: r.from, to: r.to, line, severity: 'error', message: errText.split('\n')[0].slice(0, 140) })
      }
    }
    return out
  }

  if (format === 'properties') {
    const lines = text.split('\n')
    let continued = false
    for (let i = 0; i < lines.length; i++) {
      const raw = lines[i].replace(/\r$/, '')
      const trimmed = raw.trim()
      if (continued) {
        continued = raw.endsWith('\\')
        continue
      }
      if (!trimmed || trimmed.startsWith('#') || trimmed.startsWith('!')) continue
      continued = raw.endsWith('\\')
      if (trimmed.indexOf('=') <= 0 && trimmed.indexOf(':') <= 0 && !trimmed.includes(' ')) {
        const r = lineRange(text, i + 1)
        out.push({ from: r.from, to: r.to, line: i + 1, severity: 'warning', message: 'Properties 行未检测到 = 或 : 分隔符' })
      }
    }
    return out
  }

  if (format === 'toml') {
    const lines = text.split('\n')
    let section = ''
    const seen = new Map<string, Set<string>>()
    let inBasicMulti = false
    let inLitMulti = false
    let depth = 0
    for (let i = 0; i < lines.length; i++) {
      const lineNo = i + 1
      const raw = lines[i].replace(/\r$/, '')
      if (inBasicMulti) {
        if (raw.includes('"""')) inBasicMulti = false
        continue
      }
      if (inLitMulti) {
        if (raw.includes("'''")) inLitMulti = false
        continue
      }
      const trimmed = raw.trim()
      if (!trimmed || trimmed.startsWith('#')) continue
      const r = lineRange(text, lineNo)
      if (depth > 0) {
        depth += bracketDelta(stripInlineHash(trimmed))
        if (depth < 0) {
          out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 数组括号多余闭合' })
          depth = 0
        }
        continue
      }
      if (trimmed.startsWith('[')) {
        const s = stripInlineHash(trimmed).trim()
        const isArr = s.startsWith('[[')
        const close = isArr ? ']]' : ']'
        if (!s.endsWith(close)) {
          out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 段标题未正确闭合' })
          continue
        }
        const name = s.slice(isArr ? 2 : 1, -close.length).trim()
        if (!name) {
          out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 段名称不能为空' })
          continue
        }
        section = isArr ? `${name}#${lineNo}` : name
        if (!seen.has(section)) seen.set(section, new Set())
        continue
      }
      const eq = findUnquotedChar(trimmed, '=')
      if (eq <= 0) {
        out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 行缺少 = 键值分隔符' })
        continue
      }
      const key = trimmed.slice(0, eq).trim()
      const val = trimmed.slice(eq + 1).trim()
      if (!val) {
        out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: `TOML 键 [${key}] 缺少值` })
        continue
      }
      const set = seen.get(section) || new Set<string>()
      seen.set(section, set)
      if (set.has(key)) {
        out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: `TOML 重复键: ${key}` })
      } else {
        set.add(key)
      }
      if (val.startsWith('"""') && !val.slice(3).includes('"""')) inBasicMulti = true
      else if (val.startsWith("'''") && !val.slice(3).includes("'''")) inLitMulti = true
      else if (hasUnclosedQuote(stripInlineHash(val))) {
        out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 字符串引号未闭合' })
      } else {
        const d = bracketDelta(stripInlineHash(val))
        if (d < 0) out.push({ from: r.from, to: r.to, line: lineNo, severity: 'error', message: 'TOML 数组括号多余闭合' })
        else depth = d
      }
    }
    if (inBasicMulti || inLitMulti) {
      const r = lineRange(text, lines.length)
      out.push({ from: r.from, to: r.to, line: lines.length, severity: 'error', message: 'TOML 多行字符串未闭合' })
    }
    if (depth > 0) {
      const r = lineRange(text, lines.length)
      out.push({ from: r.from, to: r.to, line: lines.length, severity: 'error', message: 'TOML 多行数组 [ 未闭合' })
    }
    return out
  }

  if (format === 'ini') {
    const lines = text.split('\n')
    for (let i = 0; i < lines.length; i++) {
      const trimmed = lines[i].trim()
      if (!trimmed || trimmed.startsWith(';') || trimmed.startsWith('#')) continue
      const r = lineRange(text, i + 1)
      if (trimmed.startsWith('[')) {
        if (!trimmed.endsWith(']') || trimmed.length <= 2) {
          out.push({ from: r.from, to: r.to, line: i + 1, severity: 'error', message: 'INI 段标题格式错误，应为 [section]' })
        }
      } else if (trimmed.indexOf('=') <= 0 && trimmed.indexOf(':') <= 0) {
        out.push({ from: r.from, to: r.to, line: i + 1, severity: 'error', message: 'INI 行缺少 = 键值分隔符' })
      }
    }
    return out
  }

  if (format === 'html') {
    const cleaned = text
      .replace(/<!--[\s\S]*?-->/g, (m) => '\n'.repeat((m.match(/\n/g) || []).length))
      .replace(/<(script|style)\b[^>]*>[\s\S]*?<\/\1\s*>/gi, (m) => '\n'.repeat((m.match(/\n/g) || []).length))
      .replace(/<!DOCTYPE[^>]*>/gi, '')
    const re = /<(\/?)([a-zA-Z][a-zA-Z0-9:-]*)(?:[^<>"']|"[^"]*"|'[^']*')*(\/?)>/g
    const stack: Array<{ tag: string; line: number }> = []
    let match: RegExpExecArray | null
    while ((match = re.exec(cleaned)) !== null) {
      const isClose = match[1] === '/'
      const tag = match[2].toLowerCase()
      const selfClose = match[3] === '/'
      if (HTML_VOID_TAGS.has(tag)) continue
      const line = cleaned.slice(0, match.index).split('\n').length
      const r = lineRange(text, line)
      if (isClose) {
        if (!stack.length) {
          out.push({ from: r.from, to: r.to, line, severity: 'warning', message: `多余闭合标签 </${tag}>` })
        } else if (stack[stack.length - 1].tag !== tag) {
          const top = stack[stack.length - 1]
          out.push({ from: r.from, to: r.to, line, severity: 'warning', message: `标签不匹配：预期 </${top.tag}>，实际 </${tag}>` })
          const hitIdx = stack.map((s) => s.tag).lastIndexOf(tag)
          if (hitIdx >= 0) stack.length = hitIdx
        } else {
          stack.pop()
        }
      } else if (!selfClose) {
        stack.push({ tag, line })
      }
    }
    for (const left of stack.reverse()) {
      const r = lineRange(text, left.line)
      out.push({ from: r.from, to: r.to, line: left.line, severity: 'warning', message: `标签 <${left.tag}> 可能未闭合` })
    }
    return out
  }

  return out
}

function prettyPrintXml(xml: string): string {
  const tokens = xml.replace(/>\s+</g, '><').replace(/(>)(<)(\/*)/g, '$1\n$2$3').split('\n')
  let pad = 0
  const lines: string[] = []
  for (const raw of tokens) {
    const line = raw.trim()
    if (!line) continue
    if (/^<\/[^>]+>/.test(line)) {
      pad = Math.max(0, pad - 1)
    }
    lines.push('  '.repeat(pad) + line)
    if (
      /^<[^!?/][^>]*[^/]>$/.test(line) &&
      !/^<([a-zA-Z0-9:-]+)(\s[^>]*)?>.*<\/\1>$/.test(line)
    ) {
      pad++
    }
  }
  return lines.join('\n') + '\n'
}

export function formatConfigContent(
  content: string,
  format: ConfigFormat
): { ok: boolean; content?: string; message?: string } {
  const text = content || ''
  if (!text.trim()) return { ok: true, content: '' }

  try {
    if (format === 'json') {
      return { ok: true, content: JSON.stringify(JSON.parse(text), null, 2) + '\n' }
    }
    if (format === 'yaml') {
      const docs = parseAllDocuments(text, { uniqueKeys: true })
      for (const doc of docs) {
        if (doc.errors?.length) {
          return { ok: false, message: `YAML 存在语法错误，请先修复再格式化：${doc.errors[0].message.split('\n')[0]}` }
        }
      }
      return {
        ok: true,
        content: docs.map((d) => d.toString({ indent: 2, lineWidth: 120 }).trimEnd()).join('\n---\n') + '\n',
      }
    }
    if (format === 'xml') {
      if (typeof DOMParser !== 'undefined') {
        const parsed = new DOMParser().parseFromString(text, 'application/xml')
        if (parsed.querySelector('parsererror')) {
          return { ok: false, message: 'XML 存在语法错误，请先修复再格式化' }
        }
      }
      return { ok: true, content: prettyPrintXml(text) }
    }
    if (format === 'properties' || format === 'ini') {
      const normalized = text
        .replace(/\r\n/g, '\n')
        .split('\n')
        .map((raw) => {
          const t = raw.trimEnd()
          const lead = t.trim()
          if (!lead || lead.startsWith('#') || lead.startsWith(';') || lead.startsWith('!') || lead.startsWith('[')) {
            return lead
          }
          const eq = findUnquotedChar(lead, '=')
          if (eq > 0) {
            const sep = format === 'ini' ? ' = ' : '='
            return `${lead.slice(0, eq).trim()}${sep}${lead.slice(eq + 1).trim()}`
          }
          return lead
        })
        .join('\n')
      return { ok: true, content: normalized.trimEnd() + '\n' }
    }
    const cleaned = text.replace(/\r\n/g, '\n').split('\n').map((l) => l.trimEnd()).join('\n')
    return { ok: true, content: cleaned.trimEnd() + '\n' }
  } catch (e: any) {
    return { ok: false, message: e?.message || '格式化失败' }
  }
}
