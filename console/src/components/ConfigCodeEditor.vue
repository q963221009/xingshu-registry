<template>
  <div class="cfg-editor-shell" :class="[{ 'is-dark': isDark, 'is-fullscreen': isFullscreen }]">
    <div class="cfg-ed-bar">
      <div class="cfg-ed-left">
        <span class="reg-pill mono fmt-pill" :class="formatMeta.tone">{{ formatMeta.badge }}</span>
        <span v-if="errorCount > 0" class="diag-pill err mono">✕ {{ errorCount }} 处语法错误</span>
        <span v-else-if="warnCount > 0" class="diag-pill warn mono">! {{ warnCount }} 处提示</span>
        <span v-else class="diag-pill ok mono">✓ 语法正常</span>
      </div>
      <div class="cfg-ed-actions">
        <el-button size="small" text :disabled="readonly" @click="doFormat">格式化</el-button>
        <el-button size="small" text :disabled="readonly" @click="insertSample">插入示例</el-button>
        <el-button size="small" text @click="openSearch">查找</el-button>
        <el-button size="small" text :class="{ 'btn-on': lineWrap }" @click="lineWrap = !lineWrap">换行</el-button>
        <el-button size="small" text @click="toggleTheme">{{ isDark ? '亮色' : '暗色' }}</el-button>
        <el-button size="small" text @click="isFullscreen = !isFullscreen">{{ isFullscreen ? '退出全屏' : '全屏' }}</el-button>
        <el-button size="small" text @click="copyAll">复制</el-button>
      </div>
    </div>

    <div ref="mountRef" class="cfg-ed-mount" :style="mountStyle" />

    <div class="cfg-ed-foot mono">
      <span>行 {{ cursorLine }}, 列 {{ cursorCol }}</span>
      <span class="sep">·</span>
      <span>共 {{ lineCount }} 行</span>
      <span class="sep">·</span>
      <span>{{ charCount }} 字符</span>
      <span class="sep">·</span>
      <span>2 空格</span>
      <span class="sep">·</span>
      <span>UTF-8</span>
      <span class="foot-right">{{ readonly ? '只读模式' : 'Ctrl+F 查找 · Ctrl+S 发布' }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Compartment, EditorState, type Extension } from '@codemirror/state'
import {
  drawSelection,
  EditorView,
  highlightActiveLine,
  highlightActiveLineGutter,
  keymap,
  lineNumbers,
} from '@codemirror/view'
import { defaultKeymap, history, historyKeymap, indentWithTab } from '@codemirror/commands'
import {
  bracketMatching,
  defaultHighlightStyle,
  foldGutter,
  foldKeymap,
  HighlightStyle,
  indentOnInput,
  indentUnit,
  StreamLanguage,
  syntaxHighlighting,
} from '@codemirror/language'
import { closeBrackets, closeBracketsKeymap } from '@codemirror/autocomplete'
import { highlightSelectionMatches, openSearchPanel, searchKeymap } from '@codemirror/search'
import { linter, lintGutter, setDiagnostics, type Diagnostic } from '@codemirror/lint'
import { tags } from '@lezer/highlight'
import { yaml } from '@codemirror/lang-yaml'
import { json } from '@codemirror/lang-json'
import { xml } from '@codemirror/lang-xml'
import { html } from '@codemirror/lang-html'
import { properties } from '@codemirror/legacy-modes/mode/properties'
import { toml } from '@codemirror/legacy-modes/mode/toml'
import {
  formatConfigContent,
  getConfigFormatMeta,
  lintConfigSyntax,
  normalizeConfigFormat,
  type ConfigFormat,
} from '../utils/configFormats'

export interface ExternalLintIssue {
  severity: string
  line?: number
  message: string
}

const props = withDefaults(
  defineProps<{
    modelValue: string
    format: ConfigFormat | string
    readonly?: boolean
    height?: string
    externalIssues?: ExternalLintIssue[]
  }>(),
  {
    readonly: false,
    height: '380px',
    externalIssues: () => [],
  }
)

const emit = defineEmits<{
  (e: 'update:modelValue', v: string): void
  (e: 'save'): void
}>()

const iniMode = {
  name: 'ini',
  startState: () => ({ afterEq: false }),
  token(stream: any, state: { afterEq: boolean }) {
    if (stream.sol()) state.afterEq = false
    if (stream.eatSpace()) return null
    if (stream.sol() && (stream.peek() === ';' || stream.peek() === '#')) {
      stream.skipToEnd()
      return 'comment'
    }
    if (stream.sol() && stream.match(/^\s*\[[^\]]+\]/)) {
      return 'heading'
    }
    const ch = stream.peek()
    if (!state.afterEq) {
      if (ch === '=' || ch === ':') {
        stream.next()
        state.afterEq = true
        return 'operator'
      }
      if (stream.match(/^[^=:\s#;]+/)) {
        return 'propertyName'
      }
    } else {
      if (ch === '"' || ch === '\'') {
        const quote = stream.next()
        let esc = false
        while (!stream.eol()) {
          const c = stream.next()
          if (c === quote && !esc) break
          esc = c === '\\' && !esc
        }
        return 'string'
      }
      if (ch === ';' || ch === '#') {
        stream.skipToEnd()
        return 'comment'
      }
      if (stream.match(/^(true|false|yes|no|on|off|null)\b/i)) {
        return 'bool'
      }
      if (stream.match(/^-?\d+(\.\d+)?\b/)) {
        return 'number'
      }
      stream.next()
      return 'string'
    }
    stream.next()
    return null
  },
}

const lightHighlight = HighlightStyle.define([
  { tag: [tags.propertyName, tags.attributeName, tags.variableName], color: '#1d4ed8', fontWeight: '500' },
  { tag: [tags.string, tags.attributeValue], color: '#047857' },
  { tag: [tags.number, tags.integer, tags.float], color: '#b45309' },
  { tag: [tags.bool, tags.null, tags.keyword], color: '#7c3aed', fontWeight: '600' },
  { tag: [tags.comment], color: '#64748b', fontStyle: 'italic' },
  { tag: [tags.tagName, tags.heading], color: '#0f766e', fontWeight: '700' },
  { tag: [tags.operator, tags.punctuation], color: '#475569' },
])

const darkHighlight = HighlightStyle.define([
  { tag: [tags.propertyName, tags.attributeName, tags.variableName], color: '#93c5fd', fontWeight: '500' },
  { tag: [tags.string, tags.attributeValue], color: '#6ee7b7' },
  { tag: [tags.number, tags.integer, tags.float], color: '#fcd34d' },
  { tag: [tags.bool, tags.null, tags.keyword], color: '#c4b5fd', fontWeight: '600' },
  { tag: [tags.comment], color: '#94a3b8', fontStyle: 'italic' },
  { tag: [tags.tagName, tags.heading], color: '#5eead4', fontWeight: '700' },
  { tag: [tags.operator, tags.punctuation], color: '#cbd5e1' },
])

const lightTheme = EditorView.theme({
  '&': { backgroundColor: '#ffffff', color: '#1e293b', fontSize: '13px' },
  '.cm-scroller': { fontFamily: 'var(--reg-font-mono)', lineHeight: '1.6', overflow: 'auto' },
  '.cm-gutters': { backgroundColor: '#f8fafc', color: '#94a3b8', borderRight: '1px solid #e2e8f2' },
  '.cm-activeLine': { backgroundColor: 'rgba(43, 69, 197, 0.045)' },
  '.cm-activeLineGutter': { backgroundColor: 'rgba(43, 69, 197, 0.08)', color: '#2b45c5', fontWeight: '600' },
  '.cm-content': { padding: '8px 0' },
})

const darkTheme = EditorView.theme(
  {
    '&': { backgroundColor: '#0f172a', color: '#e2e8f0', fontSize: '13px' },
    '.cm-scroller': { fontFamily: 'var(--reg-font-mono)', lineHeight: '1.6', overflow: 'auto' },
    '.cm-gutters': { backgroundColor: '#111827', color: '#64748b', borderRight: '1px solid #1e293b' },
    '.cm-activeLine': { backgroundColor: 'rgba(148, 163, 184, 0.08)' },
    '.cm-activeLineGutter': { backgroundColor: 'rgba(59, 130, 246, 0.16)', color: '#93c5fd', fontWeight: '600' },
    '.cm-cursor, .cm-dropCursor': { borderLeftColor: '#e2e8f0' },
    '.cm-content': { padding: '8px 0' },
    '.cm-selectionBackground, ::selection': { backgroundColor: 'rgba(59, 130, 246, 0.35)' },
  },
  { dark: true }
)

const mountRef = ref<HTMLElement | null>(null)
const isDark = ref(localStorage.getItem('dwl_reg_editor_theme') === 'dark')
const lineWrap = ref(true)
const isFullscreen = ref(false)
const cursorLine = ref(1)
const cursorCol = ref(1)
const lineCount = ref(1)
const charCount = ref(0)
const errorCount = ref(0)
const warnCount = ref(0)

const normFormat = computed<ConfigFormat>(() => normalizeConfigFormat(props.format))
const formatMeta = computed(() => getConfigFormatMeta(normFormat.value))
const mountStyle = computed(() => (isFullscreen.value ? { height: 'calc(100vh - 78px)' } : { height: props.height }))

const langComp = new Compartment()
const readOnlyComp = new Compartment()
const wrapComp = new Compartment()
const themeComp = new Compartment()
const highlightComp = new Compartment()

let view: EditorView | null = null
let syncingFromProp = false

function buildLanguageExtension(fmt: ConfigFormat): Extension {
  switch (fmt) {
    case 'yaml':
      return yaml()
    case 'json':
      return json()
    case 'xml':
      return xml()
    case 'html':
      return html()
    case 'properties':
      return StreamLanguage.define(properties)
    case 'toml':
      return StreamLanguage.define(toml)
    case 'ini':
      return StreamLanguage.define(iniMode as any)
    case 'text':
    default:
      return []
  }
}

function updateStats(state: EditorState) {
  const doc = state.doc
  const pos = state.selection.main.head
  const line = doc.lineAt(pos)
  cursorLine.value = line.number
  cursorCol.value = pos - line.from + 1
  lineCount.value = doc.lines
  charCount.value = doc.length
}

function collectDiagnostics(text: string): Diagnostic[] {
  const local = lintConfigSyntax(text, normFormat.value)
  const list: Diagnostic[] = local.map((d) => ({
    from: Math.max(0, Math.min(text.length, d.from)),
    to: Math.max(0, Math.min(text.length, Math.max(d.to, d.from))),
    severity: d.severity,
    message: d.message,
  }))
  if (props.externalIssues?.length) {
    const lines = text.split('\n')
    for (const issue of props.externalIssues) {
      const ln = issue.line && issue.line > 0 ? Math.min(lines.length, issue.line) : 1
      let from = 0
      for (let i = 0; i < ln - 1; i++) from += lines[i].length + 1
      const to = Math.min(text.length, from + Math.max(1, (lines[ln - 1] || '').length))
      list.push({
        from,
        to,
        severity: issue.severity?.toUpperCase() === 'ERROR' ? 'error' : 'warning',
        message: `[发前检查] ${issue.message}`,
      })
    }
  }
  errorCount.value = list.filter((d) => d.severity === 'error').length
  warnCount.value = list.filter((d) => d.severity === 'warning').length
  return list
}

function pushDiagnostics() {
  if (!view) return
  const text = view.state.doc.toString()
  view.dispatch(setDiagnostics(view.state, collectDiagnostics(text)))
}

function createEditor() {
  if (!mountRef.value) return
  const state = EditorState.create({
    doc: props.modelValue || '',
    extensions: [
      lineNumbers(),
      highlightActiveLineGutter(),
      foldGutter(),
      drawSelection(),
      highlightActiveLine(),
      highlightSelectionMatches(),
      history(),
      indentOnInput(),
      indentUnit.of('  '),
      bracketMatching(),
      closeBrackets(),
      lintGutter(),
      linter((v) => collectDiagnostics(v.state.doc.toString()), { delay: 260 }),
      keymap.of([
        ...closeBracketsKeymap,
        ...defaultKeymap,
        ...searchKeymap,
        ...historyKeymap,
        ...foldKeymap,
        indentWithTab,
        {
          key: 'Mod-s',
          preventDefault: true,
          run: () => {
            if (!props.readonly) emit('save')
            return true
          },
        },
        {
          key: 'Escape',
          run: () => {
            if (isFullscreen.value) {
              isFullscreen.value = false
              return true
            }
            return false
          },
        },
      ]),
      langComp.of(buildLanguageExtension(normFormat.value)),
      readOnlyComp.of([EditorState.readOnly.of(props.readonly), EditorView.editable.of(!props.readonly)]),
      wrapComp.of(lineWrap.value ? EditorView.lineWrapping : []),
      themeComp.of(isDark.value ? darkTheme : lightTheme),
      highlightComp.of([
        syntaxHighlighting(isDark.value ? darkHighlight : lightHighlight),
        syntaxHighlighting(defaultHighlightStyle, { fallback: true }),
      ]),
      EditorView.updateListener.of((update) => {
        if (update.docChanged && !syncingFromProp) {
          emit('update:modelValue', update.state.doc.toString())
        }
        if (update.docChanged || update.selectionSet) {
          updateStats(update.state)
        }
      }),
    ],
  })
  view = new EditorView({ state, parent: mountRef.value })
  updateStats(state)
  pushDiagnostics()
}

function doFormat() {
  if (!view || props.readonly) return
  const cur = view.state.doc.toString()
  const res = formatConfigContent(cur, normFormat.value)
  if (!res.ok) {
    ElMessage.warning(res.message || '格式化失败')
    return
  }
  const next = res.content ?? ''
  if (next === cur) {
    ElMessage.info('格式已规范')
    return
  }
  view.dispatch({ changes: { from: 0, to: cur.length, insert: next } })
  ElMessage.success('已格式化')
}

async function insertSample() {
  if (!view || props.readonly) return
  const cur = view.state.doc.toString()
  if (cur.trim()) {
    try {
      await ElMessageBox.confirm(`将用 ${formatMeta.value.badge} 示例模板替换当前内容，是否继续？`, '插入示例模板', {
        type: 'warning',
        confirmButtonText: '替换',
        cancelButtonText: '取消',
      })
    } catch {
      return
    }
  }
  view.dispatch({ changes: { from: 0, to: cur.length, insert: formatMeta.value.sample } })
}

function openSearch() {
  if (view) openSearchPanel(view)
}

function toggleTheme() {
  isDark.value = !isDark.value
  localStorage.setItem('dwl_reg_editor_theme', isDark.value ? 'dark' : 'light')
}

async function copyAll() {
  const txt = view ? view.state.doc.toString() : props.modelValue || ''
  try {
    await navigator.clipboard.writeText(txt)
    ElMessage.success('已复制配置内容')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

function jumpToLine(lineNo: number) {
  if (!view || lineNo <= 0) return
  const safeLine = Math.min(view.state.doc.lines, Math.max(1, Math.floor(lineNo)))
  const line = view.state.doc.line(safeLine)
  view.dispatch({
    selection: { anchor: line.from, head: line.to },
    effects: EditorView.scrollIntoView(line.from, { y: 'center' }),
  })
  view.focus()
}

defineExpose({ jumpToLine })

watch(() => props.modelValue, (val) => {
  if (!view) return
  const cur = view.state.doc.toString()
  const next = val || ''
  if (cur === next) return
  syncingFromProp = true
  try {
    view.dispatch({ changes: { from: 0, to: cur.length, insert: next } })
  } finally {
    syncingFromProp = false
  }
})

watch(normFormat, (fmt) => {
  if (!view) return
  view.dispatch({ effects: langComp.reconfigure(buildLanguageExtension(fmt)) })
  pushDiagnostics()
})

watch(() => props.readonly, (ro) => {
  if (!view) return
  view.dispatch({ effects: readOnlyComp.reconfigure([EditorState.readOnly.of(ro), EditorView.editable.of(!ro)]) })
})

watch(lineWrap, (wrap) => {
  if (!view) return
  view.dispatch({ effects: wrapComp.reconfigure(wrap ? EditorView.lineWrapping : []) })
})

watch(isDark, (dark) => {
  if (!view) return
  view.dispatch({
    effects: [
      themeComp.reconfigure(dark ? darkTheme : lightTheme),
      highlightComp.reconfigure([
        syntaxHighlighting(dark ? darkHighlight : lightHighlight),
        syntaxHighlighting(defaultHighlightStyle, { fallback: true }),
      ]),
    ],
  })
})

watch(() => props.externalIssues, () => {
  pushDiagnostics()
}, { deep: true })

onMounted(() => {
  createEditor()
})

onBeforeUnmount(() => {
  view?.destroy()
  view = null
})
</script>

<style scoped lang="scss">
.cfg-editor-shell {
  border: 1px solid var(--reg-line);
  border-radius: 10px;
  overflow: hidden;
  background: var(--reg-surface);
  display: flex;
  flex-direction: column;

  &.is-dark {
    border-color: #1e293b;
    background: #0f172a;
    .cfg-ed-bar,
    .cfg-ed-foot {
      background: #111827;
      border-color: #1e293b;
      color: #94a3b8;
    }
    .cfg-ed-actions :deep(.el-button) {
      color: #cbd5e1;
      &:hover { background: rgba(148, 163, 184, 0.14); color: #ffffff; }
    }
  }

  &.is-fullscreen {
    position: fixed;
    inset: 14px;
    z-index: 3000;
    box-shadow: var(--reg-shadow-float);
  }
}

.cfg-ed-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 10px;
  background: var(--reg-sunken);
  border-bottom: 1px solid var(--reg-line);
  flex-wrap: wrap;
}

.cfg-ed-left {
  display: flex;
  align-items: center;
  gap: 8px;
}

.fmt-pill {
  height: 20px;
  padding: 0 7px;
  font-size: 11px;
  font-weight: 700;
}

.diag-pill {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: 999px;
  &.ok { background: #e4f7ed; color: #006e37; }
  &.warn { background: #fff5de; color: #8a5a00; }
  &.err { background: #fdebed; color: #a81b29; }
}

.cfg-ed-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-wrap: wrap;
  :deep(.el-button) {
    padding: 4px 7px;
    height: 24px;
    font-size: 12px;
    margin: 0;
  }
  .btn-on {
    color: var(--reg-brand-deep);
    background: var(--reg-brand-wash);
  }
}

.cfg-ed-mount {
  width: 100%;
  min-height: 180px;
  overflow: hidden;
  :deep(.cm-editor) {
    height: 100%;
  }
  :deep(.cm-focused) {
    outline: none;
  }
}

.cfg-ed-foot {
  height: 26px;
  padding: 0 12px;
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11px;
  color: var(--reg-ink-mute);
  background: var(--reg-sunken);
  border-top: 1px solid var(--reg-line);
  white-space: nowrap;
  overflow: hidden;
  .sep { opacity: 0.5; }
  .foot-right { margin-left: auto; }
}
</style>
