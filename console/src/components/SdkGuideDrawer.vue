<template>
  <el-drawer
    :model-value="modelValue"
    title="星枢 SDK 与协议接入指南"
    size="720px"
    append-to-body
    destroy-on-close
    class="sdk-guide-drawer"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div class="guide-body">
      <!-- 交互式参数栏：实时替换全部代码片段 -->
      <div class="param-card">
        <div class="param-title">实时参数模板（修改下方值后，全部示例自动更新）</div>
        <div class="param-grid">
          <div class="pf">
            <label>HTTP 数据面地址</label>
            <el-input v-model="httpAddr" size="small" class="mono" />
          </div>
          <div class="pf">
            <label>gRPC 地址</label>
            <el-input v-model="grpcAddr" size="small" class="mono" />
          </div>
          <div class="pf">
            <label>命名空间</label>
            <el-input v-model="ns" size="small" class="mono" />
          </div>
          <div class="pf">
            <label>服务名称</label>
            <el-input v-model="serviceName" size="small" class="mono" />
          </div>
        </div>
      </div>

      <el-segmented v-model="activeTab" :options="tabOptions" block class="guide-tabs" />

      <!-- Tab 1: Spring Boot SDK -->
      <div v-if="activeTab === 'spring'" class="guide-pane">
        <div class="snippet-block">
          <div class="sb-head">
            <span>Maven 依赖（中央仓库独立坐标）</span>
            <el-button link type="primary" size="small" @click="copyCode(mavenSnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ mavenSnippet }}</code></pre>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>Gradle（Kotlin DSL）</span>
            <el-button link type="primary" size="small" @click="copyCode(gradleSnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ gradleSnippet }}</code></pre>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>application.yml（自动注册 + 配置热刷新 + 泳道）</span>
            <el-button link type="primary" size="small" @click="copyCode(ymlSnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ ymlSnippet }}</code></pre>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>声明式热监听与 OpenFeature 特性开关</span>
            <el-button link type="primary" size="small" @click="copyCode(javaSnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ javaSnippet }}</code></pre>
        </div>
      </div>

      <!-- Tab 2: 8 种配置格式 -->
      <div v-else-if="activeTab === 'formats'" class="guide-pane">
        <p class="pane-desc">
          服务端、CodeMirror 6 控制台编辑器与 Java SDK（<code>DwlConfigPropertySourceParser</code>）已完全对齐以下 8 种格式：
        </p>
        <el-table :data="formatRows" size="small" stripe>
          <el-table-column prop="format" label="格式" width="110">
            <template #default="{ row }"><span class="reg-pill info mono">{{ row.format }}</span></template>
          </el-table-column>
          <el-table-column prop="ext" label="推荐后缀" width="130">
            <template #default="{ row }"><span class="mono">{{ row.ext }}</span></template>
          </el-table-column>
          <el-table-column prop="desc" label="SDK 解析策略与说明" min-width="240" />
        </el-table>

        <div class="snippet-block" style="margin-top: 14px">
          <div class="sb-head">
            <span>灰度匹配规则表达式示例</span>
            <el-button link type="primary" size="small" @click="copyCode(graySnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ graySnippet }}</code></pre>
        </div>
      </div>

      <!-- Tab 3: 前端与 AI 接入 -->
      <div v-else-if="activeTab === 'web-ai'" class="guide-pane">
        <div class="snippet-block">
          <div class="sb-head">
            <span>拉取前端微应用灰度 Manifest</span>
            <el-button link type="primary" size="small" @click="copyCode(manifestCurl)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ manifestCurl }}</code></pre>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>AI / MCP 资产自注册（立即探活）</span>
            <el-button link type="primary" size="small" @click="copyCode(aiRegisterCurl)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ aiRegisterCurl }}</code></pre>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>浏览器运行时（泳道染色 + 特性开关）</span>
            <el-button link type="primary" size="small" @click="copyCode(webRuntimeSnippet)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ webRuntimeSnippet }}</code></pre>
        </div>
      </div>

      <!-- Tab 4: HTTP & gRPC -->
      <div v-else-if="activeTab === 'protocol'" class="guide-pane">
        <p class="pane-desc">
          所有数据面接口均需携带请求头 <code class="mono">X-Dwl-Registry-Token: &lt;YOUR_TOKEN&gt;</code>，公网 Ingress 必须禁止暴露 <code class="mono">/v1/data/**</code>。
        </p>
        <el-table :data="apiRows" size="small" stripe>
          <el-table-column prop="method" label="方法" width="84">
            <template #default="{ row }"><span class="reg-pill neutral mono">{{ row.method }}</span></template>
          </el-table-column>
          <el-table-column prop="path" label="路径" min-width="230">
            <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.path }}</span></template>
          </el-table-column>
          <el-table-column prop="desc" label="用途" min-width="180" />
        </el-table>

        <div class="snippet-block" style="margin-top: 14px">
          <div class="sb-head">
            <span>gRPC 双向流帧协议（/dwl.registry.v1.RegistryStream/Connect）</span>
          </div>
          <pre class="code-box mono"><code>上行帧 (Client → Server)：REGISTER | HEARTBEAT | DEREGISTER | SUBSCRIBE | CONFIG_WATCH
下行帧 (Server → Client)：PUSH_SERVICE | PUSH_CONFIG | ACK
鉴权 Header：x-dwl-registry-token: &lt;YOUR_TOKEN&gt;</code></pre>
        </div>
      </div>

      <!-- Tab 5: 中央仓库发布 -->
      <div v-else class="guide-pane">
        <div class="release-steps">
          <div class="rs-item">
            <span class="rs-num mono">1</span>
            <div>
              <strong>直接从 Maven 中央仓库引入（已正式发布）</strong>
              <p><code>cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0</code> 已上架 Maven Central 与阿里云公共镜像，业务项目可直接引用，无需额外仓库配置。</p>
            </div>
          </div>
          <div class="rs-item">
            <span class="rs-num mono">2</span>
            <div>
              <strong>配置 GPG 签名密钥并上传公钥</strong>
              <p>Maven Central 强制要求 PGP <code>.asc</code> 签名，上传公钥至 <code>keyserver.ubuntu.com</code> 与 <code>keys.openpgp.org</code>。</p>
            </div>
          </div>
          <div class="rs-item">
            <span class="rs-num mono">3</span>
            <div>
              <strong>使用独立 pom-central.xml 一键预检与发布</strong>
              <p>该 POM 零内部父工程依赖、零私有仓库声明，自动打包主 jar、sources.jar 与 javadoc.jar。</p>
            </div>
          </div>
        </div>

        <div class="snippet-block">
          <div class="sb-head">
            <span>预检与正式发布命令</span>
            <el-button link type="primary" size="small" @click="copyCode(centralCmds)">复制</el-button>
          </div>
          <pre class="code-box mono"><code>{{ centralCmds }}</code></pre>
        </div>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

const props = defineProps<{
  modelValue: boolean
  namespaceId: string
  grpcPort: number
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
}>()

const activeTab = ref<'spring' | 'formats' | 'web-ai' | 'protocol' | 'central'>('spring')
const httpAddr = ref('http://dwl-registry:9008')
const grpcAddr = ref(`dwl-registry:${props.grpcPort || 9009}`)
const ns = ref(props.namespaceId || 'prod')
const serviceName = ref('order-service')

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      ns.value = props.namespaceId || 'prod'
      grpcAddr.value = `dwl-registry:${props.grpcPort || 9009}`
    }
  }
)

const tabOptions = [
  { label: 'Spring Boot SDK', value: 'spring' },
  { label: '8 种配置格式', value: 'formats' },
  { label: '前端与 AI', value: 'web-ai' },
  { label: 'HTTP & gRPC', value: 'protocol' },
  { label: '中央仓库发布', value: 'central' },
]

const parsedGrpc = computed(() => {
  const raw = grpcAddr.value.trim()
  const idx = raw.lastIndexOf(':')
  if (idx > 0 && idx < raw.length - 1) {
    return { host: raw.slice(0, idx), port: raw.slice(idx + 1) }
  }
  return { host: raw || 'dwl-registry', port: '9009' }
})

const mavenSnippet = computed(() => `<dependency>
    <groupId>cn.duowanglian</groupId>
    <artifactId>xingshu-registry-spring-boot-starter</artifactId>
    <version>1.1.0</version>
</dependency>`)

const gradleSnippet = computed(
  () => `implementation("cn.duowanglian:xingshu-registry-spring-boot-starter:1.1.0")`
)

const ymlSnippet = computed(() => `spring:
  application:
    name: ${serviceName.value}
  config:
    import:
      - optional:dwl-registry:${serviceName.value}.yml
      - optional:dwl-registry:feature-rules.json?group=DEFAULT_GROUP

dwl:
  registry:
    enabled: true
    server-http-addr: ${httpAddr.value}
    grpc-host: ${parsedGrpc.value.host}
    grpc-port: ${parsedGrpc.value.port}
    token: \${DWL_REGISTRY_TOKEN:<YOUR_TOKEN>}
    namespace-id: ${ns.value}
    group-name: DEFAULT_GROUP
    lane: \${APP_LANE:}`)

const javaSnippet = computed(() => `@Component
public class DynamicHook {
    @Resource
    private DwlOpenFeatureClient featureClient;

    @RegistryConfigListener(dataId = "${serviceName.value}.yml")
    public void onConfigChanged(String content) {
        // 毫秒级推送变更回调
    }

    public boolean hitGray(String tenantId) {
        return featureClient.getBoolean("biz.new_flow", tenantId, Map.of(), false);
    }
}`)

const graySnippet = `按泳道 / IP 灰度：lane:canary,ip:10.0.0.12
按流量百分比灰度：percentage:20`

const formatRows = [
  { format: 'yaml', ext: '.yml / .yaml', desc: 'YamlPropertySourceLoader 展平为点分键，支持多文档与 @RefreshScope' },
  { format: 'properties', ext: '.properties', desc: 'PropertiesPropertySourceLoader 标准键值解析' },
  { format: 'json', ext: '.json', desc: '无损展平为点分键，适合规则、阈值与结构化参数' },
  { format: 'xml', ext: '.xml', desc: '安全 DOM 解析（禁用 DOCTYPE/外部实体防 XXE），保留原始全文键' },
  { format: 'toml', ext: '.toml', desc: '轻量零依赖解析，支持 [section]、数组、布尔与数字类型' },
  { format: 'ini', ext: '.ini / .conf', desc: '支持 [section] 与 ;/# 注释，输出 section.key' },
  { format: 'html', ext: '.html / .htm', desc: '安全封装原文键，避免模板启动报错，回调可读取完整 HTML' },
  { format: 'text', ext: '.txt', desc: '安全封装纯文本内容，适合脚本、白名单与提示文案' },
]

const manifestCurl = computed(
  () => `curl -fsS -H "X-Dwl-Registry-Token: <YOUR_TOKEN>" \\
  "${httpAddr.value}/v1/data/frontend/manifest?namespaceId=${ns.value}&appType=QIANKUN_MICRO_APP"`
)

const aiRegisterCurl = computed(
  () => `curl -fsS -X POST "${httpAddr.value}/v1/data/ai/register?probeNow=true" \\
  -H "Content-Type: application/json" \\
  -H "X-Dwl-Registry-Token: <YOUR_TOKEN>" \\
  -d '{"namespaceId":"${ns.value}","assetCode":"demo-mcp","assetName":"Demo MCP","assetType":"MCP_HTTP","endpointUrl":"http://${serviceName.value}:8080/mcp"}'`
)

const webRuntimeSnippet = `import { initXingshuLaneFromUrl, loadXingshuFeatureFlags, isXingshuFeatureEnabled } from '@dwl/shared'

initXingshuLaneFromUrl() // 解析 URL ?lane=canary 并写入 sessionStorage
await loadXingshuFeatureFlags('/admin-api')
const enabled = isXingshuFeatureEnabled('ui.new_dashboard', false)`

const apiRows = [
  { method: 'POST', path: '/v1/data/instances/register', desc: '注册服务实例' },
  { method: 'POST', path: '/v1/data/instances/heartbeat', desc: '实例心跳续租' },
  { method: 'GET', path: '/v1/data/instances', desc: '发现健康实例快照' },
  { method: 'GET', path: '/v1/data/cluster/nodes', desc: '动态发现集群在线节点' },
  { method: 'GET', path: '/v1/data/configs', desc: '拉取配置（支持 lane/clientIp 灰度）' },
  { method: 'POST', path: '/v1/data/configs/publish', desc: '发布动态配置' },
  { method: 'POST', path: '/v1/data/configs/check', desc: '批量 MD5 变更对账' },
  { method: 'POST', path: '/v1/data/flags/evaluate', desc: 'OpenFeature 开关求值' },
  { method: 'GET', path: '/v1/data/traffic/policies', desc: '拉取启用中的流量路由策略' },
  { method: 'POST', path: '/v1/data/telemetry/edges', desc: '批量上报实测调用链边' },
]

const centralCmds = `# 本地预检（不签名不上传，校验 jar / sources / javadoc / metadata）
mvn -f dwl-admin-server/dwl-registry-starter/pom-central.xml clean verify -Dgpg.skip=true

# 正式发布到 Sonatype Central Portal（默认 cn.duowanglian）
mvn -f dwl-admin-server/dwl-registry-starter/pom-central.xml clean deploy

# 使用个人 GitHub 命名空间发布
mvn -f dwl-admin-server/dwl-registry-starter/pom-central.xml clean deploy \\
  -Dcentral.groupId=io.github.<your-github-id> -Dcentral.version=1.1.0`

async function copyCode(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制到剪贴板')
  } catch {
    ElMessage.warning('请手动选中复制')
  }
}
</script>

<style scoped lang="scss">
.guide-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.param-card {
  padding: 13px 14px;
  border-radius: 12px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
}

.param-title {
  font-size: 12px;
  font-weight: 700;
  color: var(--reg-ink-body);
  margin-bottom: 10px;
}

.param-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 9px 12px;
}

.pf {
  display: flex;
  flex-direction: column;
  gap: 4px;
  label {
    font-size: 11px;
    font-weight: 600;
    color: var(--reg-ink-mute);
  }
}

.guide-tabs {
  margin-top: 2px;
}

.guide-pane {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.pane-desc {
  margin: 0;
  font-size: 12.5px;
  color: var(--reg-ink-body);
  line-height: 1.5;
  code {
    background: var(--reg-sunken);
    padding: 1px 5px;
    border-radius: 5px;
    font-size: 12px;
  }
}

.snippet-block {
  border: 1px solid var(--reg-line);
  border-radius: 11px;
  overflow: hidden;
  background: #0f172a;
}

.sb-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 7px 12px;
  background: #1e293b;
  color: #cbd5e1;
  font-size: 12px;
  font-weight: 600;
  :deep(.el-button) {
    color: #93c5fd;
  }
}

.code-box {
  margin: 0;
  padding: 12px 14px;
  color: #e2e8f0;
  font-size: 12px;
  line-height: 1.55;
  overflow-x: auto;
  white-space: pre;
}

.release-steps {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.rs-item {
  display: flex;
  gap: 11px;
  padding: 12px 14px;
  border-radius: 11px;
  border: 1px solid var(--reg-line);
  background: var(--reg-surface);
  p {
    margin: 4px 0 0;
    font-size: 12.5px;
    color: var(--reg-ink-mute);
    line-height: 1.5;
  }
  code {
    background: var(--reg-sunken);
    padding: 1px 5px;
    border-radius: 4px;
    font-size: 11.5px;
    color: var(--reg-brand-deep);
  }
}

.rs-num {
  width: 24px;
  height: 24px;
  border-radius: 999px;
  background: var(--reg-brand-wash);
  color: var(--reg-brand-deep);
  font-weight: 800;
  font-size: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
</style>
