<template>
  <div class="overview-wrap stagger-in">
    <!-- 顶部控制面态势 Hero 卡 -->
    <section class="hero-card" :class="abnormalTotal > 0 ? 'is-warn' : 'is-ok'">
      <div class="hero-main">
        <!-- SVG 环形健康度仪表盘 -->
        <div class="health-ring-wrap" :title="`综合健康度 ${overallHealthPct}%`">
          <svg class="health-ring" viewBox="0 0 80 80" aria-hidden="true">
            <circle class="ring-track" cx="40" cy="40" r="33" />
            <circle
              class="ring-value"
              :class="healthTone"
              cx="40"
              cy="40"
              r="33"
              :stroke-dasharray="RING_CIRCUMFERENCE"
              :stroke-dashoffset="ringDashOffset"
            />
          </svg>
          <div class="ring-center">
            <span class="ring-num mono" :class="healthTone">{{ overallHealthPct }}<small>%</small></span>
            <span class="ring-lbl">健康度</span>
          </div>
        </div>

        <!-- 状态标题与协议遥测芯片 -->
        <div class="hero-info">
          <div class="hero-eyebrow">
            <span class="reg-pill" :class="abnormalTotal > 0 ? 'warn' : 'ok'">
              <i class="dot pulse" />
              {{ abnormalTotal > 0 ? `发现 ${abnormalTotal} 项异常资产` : '全链路健康运行' }}
            </span>
            <span class="reg-pill info">
              {{ clusterModeLabel }}
            </span>
            <span v-if="data?.nodeId" class="hero-node mono" :title="`当前接入控制面节点：${data.nodeId}`">
              节点 {{ data.nodeId }}
            </span>
          </div>

          <h2 class="hero-title">
            <template v-if="abnormalTotal > 0">
              <template v-if="abnormalServices > 0">异常微服务 {{ abnormalServices }} 个</template>
              <template v-if="abnormalServices > 0 && (unhealthyFrontends > 0 || unhealthyAi > 0)"> · </template>
              <template v-if="unhealthyFrontends > 0">待核查前端 {{ unhealthyFrontends }} 个</template>
              <template v-if="unhealthyFrontends > 0 && unhealthyAi > 0"> · </template>
              <template v-if="unhealthyAi > 0">异常 AI 资产 {{ unhealthyAi }} 项</template>
            </template>
            <template v-else>
              控制面运行平稳，全平面资产在线受控
            </template>
          </h2>

          <div class="telemetry-row">
            <span class="telemetry-chip mono">
              <i class="tc-dot" :class="data?.grpcRunning === false ? 'err' : 'ok'" />
              gRPC :{{ data?.grpcPort ?? 9009 }}
            </span>
            <span class="telemetry-chip">
              <i class="tc-dot" :class="data?.dbReady === false ? 'err' : 'ok'" />
              PostgreSQL {{ data?.dbReady === false ? '异常' : '已就绪' }}
            </span>
            <span class="telemetry-chip">
              <i class="tc-dot" :class="data?.clusterSyncActive ? 'ok' : 'neutral'" />
              集群同步 {{ data?.clusterSyncActive ? '实时广播' : '单机模式' }}
            </span>
            <span class="telemetry-chip">
              <el-icon size="12"><Lock /></el-icon>
              {{ data?.pqcMode === 'STRICT_PQC_ONLY' ? 'ML-KEM-768 抗量子单轨' : '后量子双向隧道' }}
            </span>
            <span class="telemetry-chip mono">
              <el-icon size="12"><Clock /></el-icon>
              已运行 {{ formatUptime(data?.uptimeSec ?? 0) }}
            </span>
          </div>
        </div>
      </div>

      <div class="hero-actions">
        <el-button
          v-if="abnormalServices > 0"
          type="warning"
          @click="$emit('navigate', { tab: 'services', filter: 'ABNORMAL' })"
        >
          查看异常服务
        </el-button>
        <el-button
          v-else-if="unhealthyFrontends > 0 || unhealthyAi > 0"
          type="warning"
          plain
          @click="$emit('navigate', { tab: 'apps' })"
        >
          核查应用与 AI
        </el-button>
        <el-button type="primary" @click="$emit('navigate', { tab: 'topology' })">
          <el-icon><Share /></el-icon>
          <span>全景拓扑</span>
        </el-button>
        <el-button
          v-if="canWrite"
          plain
          @click="$emit('navigate', { tab: 'configs', createConfig: true })"
        >
          <el-icon><Plus /></el-icon>
          <span>新建配置</span>
        </el-button>
        <el-button plain @click="handleRefresh">
          <el-icon><Refresh /></el-icon>
          <span>刷新</span>
        </el-button>
      </div>
    </section>

    <!-- 4 张高质感 Bento KPI 指标卡 -->
    <section class="kpi-bento">
      <!-- 1. 微服务与健康实例 -->
      <button class="kpi-card tone-green" @click="$emit('navigate', { tab: 'services' })">
        <div class="kpi-top">
          <div class="kpi-head-left">
            <div class="reg-tile green"><el-icon><Cpu /></el-icon></div>
            <span class="kpi-label">微服务与健康实例</span>
          </div>
          <div class="kpi-head-right">
            <span class="reg-pill mono" :class="abnormalServices > 0 ? 'warn' : 'ok'" style="height: 22px; font-size: 11px">
              {{ instanceHealthPct }}%
            </span>
            <el-icon class="kpi-arrow"><ArrowRight /></el-icon>
          </div>
        </div>
        <div class="kpi-value mono">
          {{ fmt(data?.healthyInstanceCount) }}<small>/{{ fmt(data?.instanceCount) }}</small>
        </div>
        <div class="kpi-bar-track">
          <div
            class="kpi-bar-fill meter-fill"
            :class="instanceHealthPct >= 98 ? 'green' : instanceHealthPct >= 80 ? 'amber' : 'coral'"
            :style="{ width: `${instanceHealthPct}%` }"
          />
        </div>
        <div class="kpi-foot">
          <span>托管 <strong>{{ fmt(data?.serviceCount) }}</strong> 个服务</span>
          <span :class="abnormalServices > 0 ? 'txt-warn' : 'txt-mute'">
            异常 <strong>{{ fmt(abnormalServices) }}</strong> 个
          </span>
        </div>
      </button>

      <!-- 2. 动态配置与特性开关 -->
      <button class="kpi-card tone-blue" @click="$emit('navigate', { tab: 'configs' })">
        <div class="kpi-top">
          <div class="kpi-head-left">
            <div class="reg-tile blue"><el-icon><Document /></el-icon></div>
            <span class="kpi-label">动态配置与特性开关</span>
          </div>
          <div class="kpi-head-right">
            <span class="reg-pill violet mono" style="height: 22px; font-size: 11px">
              密文 {{ encryptedConfigPct }}%
            </span>
            <el-icon class="kpi-arrow"><ArrowRight /></el-icon>
          </div>
        </div>
        <div class="kpi-value mono">
          {{ fmt(data?.configCount) }}<small> 项</small>
        </div>
        <div class="kpi-bar-track segmented" :title="`密文配置 ${fmt(data?.encryptedConfigCount)} 项 · 普通配置 ${plainConfigCount} 项`">
          <div class="kpi-seg violet" :style="{ width: `${configEncryptedWidth}%` }" />
          <div class="kpi-seg blue" :style="{ width: `${configPlainWidth}%` }" />
        </div>
        <div class="kpi-foot">
          <span>密文加密 <strong>{{ fmt(data?.encryptedConfigCount) }}</strong> 项</span>
          <span class="txt-mute">特性开关 <strong>{{ fmt(data?.featureFlagCount) }}</strong> 项</span>
        </div>
      </button>

      <!-- 3. 前端微应用与 AI 资产 -->
      <button class="kpi-card tone-cyan" @click="$emit('navigate', { tab: 'apps' })">
        <div class="kpi-top">
          <div class="kpi-head-left">
            <div class="reg-tile cyan"><el-icon><Grid /></el-icon></div>
            <span class="kpi-label">前端微应用与 AI 资产</span>
          </div>
          <div class="kpi-head-right">
            <span
              class="reg-pill"
              :class="unhealthyFrontends + unhealthyAi > 0 ? 'warn' : 'ok'"
              style="height: 22px; font-size: 11px"
            >
              {{ unhealthyFrontends + unhealthyAi > 0 ? `异常 ${unhealthyFrontends + unhealthyAi}` : '全部健康' }}
            </span>
            <el-icon class="kpi-arrow"><ArrowRight /></el-icon>
          </div>
        </div>
        <div class="kpi-value mono">
          {{ fmt(totalAppAiCount) }}<small> 项</small>
        </div>
        <div class="kpi-bar-track segmented" :title="`前端微应用 ${fmt(data?.frontendAppCount)} 项 · AI/MCP 资产 ${fmt(data?.aiAssetCount)} 项`">
          <div class="kpi-seg cyan" :style="{ width: `${frontendSharePct}%` }" />
          <div class="kpi-seg violet" :style="{ width: `${aiSharePct}%` }" />
        </div>
        <div class="kpi-foot">
          <span>前端 <strong>{{ fmt(data?.frontendHealthyCount) }}/{{ fmt(data?.frontendAppCount) }}</strong> 健康</span>
          <span class="txt-mute">AI 资产 <strong>{{ fmt(data?.aiAssetCount) }}</strong> 项</span>
        </div>
      </button>

      <!-- 4. 实测调用边与集群长连 -->
      <button class="kpi-card tone-violet" @click="$emit('navigate', { tab: 'topology' })">
        <div class="kpi-top">
          <div class="kpi-head-left">
            <div class="reg-tile violet"><el-icon><Share /></el-icon></div>
            <span class="kpi-label">实测调用边与集群长连</span>
          </div>
          <div class="kpi-head-right">
            <span class="reg-pill cyan" style="height: 22px; font-size: 11px">实时观测</span>
            <el-icon class="kpi-arrow"><ArrowRight /></el-icon>
          </div>
        </div>
        <div class="kpi-value mono">
          {{ fmt(data?.observedTraceEdgeCount) }}<small> 条边</small>
        </div>
        <div class="kpi-bar-track segmented" title="各集群节点 gRPC 活跃长连分布占比">
          <template v-if="nodeStreamSegments.length">
            <div
              v-for="seg in nodeStreamSegments"
              :key="seg.nodeId"
              class="kpi-seg"
              :style="{ width: `${seg.pct}%`, background: seg.color }"
              :title="`${seg.nodeId}: ${seg.streams} 条长连 (${seg.pctLabel}%)`"
            />
          </template>
          <div v-else class="kpi-seg muted" style="width: 100%" />
        </div>
        <div class="kpi-foot">
          <span>活跃长连 <strong>{{ fmt(totalGrpcStreams) }}</strong></span>
          <span class="txt-mute">流量策略 <strong>{{ fmt(data?.trafficPolicyCount) }}</strong> 条</span>
        </div>
      </button>
    </section>

    <!-- 非对称双栏主工作区 -->
    <div class="overview-grid">
      <!-- 左栏：集群节点 + 近期控制面变更动态 -->
      <div class="col-main">
        <!-- 卡片 1：集群高可用节点与资源态势 -->
        <section class="reg-card section-card">
          <div class="section-head">
            <div class="head-left">
              <div class="reg-tile blue"><el-icon><Monitor /></el-icon></div>
              <div>
                <h3>集群高可用节点与资源态势</h3>
                <span class="hint">实时监控各控制面节点 JVM 堆水位、gRPC 长连负载与心跳健康</span>
              </div>
            </div>
            <div class="head-badges">
              <span class="reg-pill neutral mono">总长连 {{ fmt(totalGrpcStreams) }}</span>
              <span class="reg-pill neutral mono">总堆 {{ clusterHeapUsedMb }}/{{ clusterHeapMaxMb }} MB</span>
              <span class="reg-pill ok mono"><i class="dot pulse" />{{ clusterNodesList.length }} 在线</span>
            </div>
          </div>

          <el-empty v-if="!clusterNodesList.length" description="暂无集群节点数据" :image-size="60" />
          <div v-else class="node-list">
            <button
              v-for="node in clusterNodesList"
              :key="node.nodeId"
              class="node-card"
              :class="{ 'is-self': node.self }"
              @click="openNodeDetail(node)"
            >
              <div class="nc-top">
                <div class="nc-id-group">
                  <span class="nc-status-dot" />
                  <span class="nc-id mono">{{ node.nodeId }}</span>
                  <span v-if="node.self" class="reg-pill info" style="height: 20px; font-size: 11px">当前接入</span>
                </div>
                <div class="nc-pills mono">
                  <span class="mini-pill">{{ node.podIp }}:{{ node.grpcPort }}</span>
                  <span class="mini-pill">运行 {{ formatUptime(node.uptimeSec) }}</span>
                </div>
              </div>

              <div class="node-meters">
                <div class="meter-item">
                  <div class="mi-head">
                    <span>JVM 堆内存</span>
                    <span class="mono">
                      {{ node.heapUsedMb }} / {{ node.heapMaxMb }} MB
                      <strong :class="`txt-${heapTone(nodeHeapPct(node))}`">{{ nodeHeapPct(node) }}%</strong>
                    </span>
                  </div>
                  <div class="mi-track">
                    <div
                      class="mi-fill"
                      :class="heapTone(nodeHeapPct(node))"
                      :style="{ width: `${nodeHeapPct(node)}%` }"
                    />
                  </div>
                </div>

                <div class="meter-item">
                  <div class="mi-head">
                    <span>gRPC 长连分发</span>
                    <span class="mono">
                      {{ node.activeGrpcStreams }} 条
                      <strong class="txt-brand">{{ nodeStreamPct(node) }}%</strong>
                    </span>
                  </div>
                  <div class="mi-track">
                    <div class="mi-fill brand" :style="{ width: `${nodeStreamPct(node)}%` }" />
                  </div>
                </div>
              </div>

              <div class="nc-foot">
                <div class="nc-meta mono">
                  <span>托管服务 <strong>{{ node.serviceCount }}</strong></span>
                  <span class="sep">·</span>
                  <span>健康实例 <strong>{{ node.healthyInstanceCount }}/{{ node.instanceCount }}</strong></span>
                  <span class="sep">·</span>
                  <span>心跳 {{ formatHeartbeat(node.lastHeartbeatMs) }}</span>
                </div>
                <span class="nc-more">
                  查看明细 <el-icon size="12"><ArrowRight /></el-icon>
                </span>
              </div>
            </button>
          </div>
        </section>

        <!-- 卡片 2：近期控制面变更动态（严格仅 canWrite 用户请求审计接口） -->
        <section v-if="canWrite" class="reg-card section-card">
          <div class="section-head">
            <div class="head-left">
              <div class="reg-tile amber"><el-icon><Document /></el-icon></div>
              <div>
                <h3>近期控制面变更动态</h3>
                <span class="hint">实时汇总配置发布、实例治理与安全认证等关键审计事件</span>
              </div>
            </div>
            <el-button link type="primary" @click="$emit('navigate', { tab: 'security' })">
              全部审计 <el-icon size="12" style="margin-left: 2px"><ArrowRight /></el-icon>
            </el-button>
          </div>

          <div v-if="loadingAudits && !recentAudits.length" class="audit-placeholder">
            正在加载近期变更记录...
          </div>
          <el-empty v-else-if="!recentAudits.length" description="暂无近期变更记录" :image-size="52" />
          <div v-else class="audit-list">
            <div v-for="item in recentAudits" :key="item.id" class="audit-row">
              <span class="audit-dot" :class="riskDotClass(item.riskLevel)" :title="`风险级别：${item.riskLevel}`" />
              <div class="audit-content">
                <div class="audit-line">
                  <span class="audit-action">{{ formatAuditAction(item.action) }}</span>
                  <span class="reg-pill neutral mono" style="height: 20px; font-size: 11px">
                    {{ item.category || 'OPS' }}
                  </span>
                  <span class="audit-target mono" :title="item.target">{{ item.target || '-' }}</span>
                </div>
              </div>
              <div class="audit-meta">
                <span class="audit-op">{{ item.operator || '-' }}</span>
                <span class="audit-time mono" :title="item.createTime">{{ formatRelativeTime(item.createTime) }}</span>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- 右栏：命名空间分布 + 控制面引擎参数 -->
      <div class="col-side">
        <!-- 卡片 3：命名空间隔离与资产分布 -->
        <section class="reg-card section-card">
          <div class="section-head">
            <div class="head-left">
              <div class="reg-tile green"><el-icon><Collection /></el-icon></div>
              <div>
                <h3>命名空间隔离</h3>
                <span class="hint">按环境或业务域隔离微服务与动态配置</span>
              </div>
            </div>
            <el-button v-if="canWrite" size="small" type="primary" @click="openCreateNs">
              <el-icon><Plus /></el-icon>
              <span>新建空间</span>
            </el-button>
          </div>

          <div class="ns-legend">
            <span class="lg-item"><i class="lg-dot green" />微服务</span>
            <span class="lg-item"><i class="lg-dot blue" />配置</span>
            <span class="lg-total mono">共 {{ namespaces.length }} 个空间</span>
          </div>

          <el-empty v-if="!namespaces.length" description="暂无命名空间" :image-size="56" />
          <div v-else class="ns-list">
            <div v-for="ns in namespaces" :key="ns.namespaceId" class="ns-card">
              <div class="ns-top">
                <div class="ns-identity">
                  <span class="ns-env-dot" :class="nsEnvTone(ns.namespaceId)" />
                  <div class="ns-names">
                    <span class="ns-name">{{ ns.namespaceName }}</span>
                    <span class="ns-id mono">{{ ns.namespaceId }}</span>
                  </div>
                </div>
                <div class="ns-actions">
                  <el-button
                    link
                    type="primary"
                    size="small"
                    @click="$emit('navigate', { tab: 'services', namespaceId: ns.namespaceId })"
                  >
                    服务
                  </el-button>
                  <el-button
                    link
                    type="primary"
                    size="small"
                    @click="$emit('navigate', { tab: 'configs', namespaceId: ns.namespaceId })"
                  >
                    配置
                  </el-button>
                  <el-popconfirm
                    v-if="canWrite && !['public', 'dev', 'prod'].includes(ns.namespaceId)"
                    :title="`确认删除空间 ${ns.namespaceId}？`"
                    @confirm="deleteNs(ns.namespaceId)"
                  >
                    <template #reference>
                      <el-button link type="danger" size="small">删除</el-button>
                    </template>
                  </el-popconfirm>
                </div>
              </div>

              <div class="ns-bar-track" :title="`服务 ${ns.serviceCount} 个 · 配置 ${ns.configCount} 项`">
                <div class="ns-bar-seg green" :style="{ width: `${nsBarWidths(ns).svc}%` }" />
                <div class="ns-bar-seg blue" :style="{ width: `${nsBarWidths(ns).cfg}%` }" />
              </div>

              <div class="ns-foot">
                <div class="ns-counts mono">
                  <span>服务 <strong>{{ ns.serviceCount }}</strong></span>
                  <span class="sep">·</span>
                  <span>配置 <strong>{{ ns.configCount }}</strong></span>
                </div>
                <span v-if="ns.description" class="ns-desc" :title="ns.description">{{ ns.description }}</span>
              </div>
            </div>
          </div>
        </section>

        <!-- 卡片 4：控制面引擎参数与治理能力 -->
        <section class="reg-card section-card">
          <div class="section-head">
            <div class="head-left">
              <div class="reg-tile violet"><el-icon><Setting /></el-icon></div>
              <div>
                <h3>控制面引擎参数</h3>
                <span class="hint">推送防抖、雪崩保护与治理资产汇总</span>
              </div>
            </div>
            <el-button
              v-if="canWrite"
              link
              type="primary"
              @click="$emit('navigate', { tab: 'security' })"
            >
              安全中心 <el-icon size="12" style="margin-left: 2px"><ArrowRight /></el-icon>
            </el-button>
          </div>

          <div class="spec-grid">
            <div class="spec-tile">
              <span class="st-label">推送防抖窗口</span>
              <span class="st-value mono">{{ data?.pushCoalesceMs ?? 0 }} <small>ms</small></span>
              <span class="st-sub">聚合高频变更减压推送</span>
            </div>

            <div class="spec-tile">
              <span class="st-label">雪崩保护阈值</span>
              <span class="st-value mono">{{ protectThresholdPct }}<small>%</small></span>
              <span class="st-sub">健康比例低于阈值时触发保护</span>
            </div>

            <button
              class="spec-tile is-link"
              @click="$emit('navigate', { tab: 'configs', subTab: 'flags' })"
            >
              <span class="st-label">特性开关 / 流量策略</span>
              <span class="st-value mono">{{ fmt(data?.featureFlagCount) }} / {{ fmt(data?.trafficPolicyCount) }}</span>
              <span class="st-sub st-link">进入治理配置 <el-icon size="11"><ArrowRight /></el-icon></span>
            </button>

            <button
              v-if="canWrite"
              class="spec-tile is-link"
              @click="$emit('navigate', { tab: 'security' })"
            >
              <span class="st-label">管控成员 / 密文配置</span>
              <span class="st-value mono">{{ fmt(data?.userCount) }} / {{ fmt(data?.encryptedConfigCount) }}</span>
              <span class="st-sub st-link">进入安全中心 <el-icon size="11"><ArrowRight /></el-icon></span>
            </button>
            <div v-else class="spec-tile">
              <span class="st-label">管控成员 / 密文配置</span>
              <span class="st-value mono">{{ fmt(data?.userCount) }} / {{ fmt(data?.encryptedConfigCount) }}</span>
              <span class="st-sub">抗量子信封加密存储</span>
            </div>
          </div>
        </section>
      </div>
    </div>

    <!-- 节点运行明细弹窗 -->
    <el-dialog
      v-model="nodeDialogVisible"
      title="集群节点运行明细"
      width="500px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div v-if="selectedNode" class="node-detail">
        <div class="nd-banner">
          <div class="nd-id-row">
            <span class="nc-status-dot" />
            <strong class="mono">{{ selectedNode.nodeId }}</strong>
            <span v-if="selectedNode.self" class="reg-pill info" style="height: 20px; font-size: 11px">当前接入</span>
          </div>
          <span class="reg-pill ok mono">{{ selectedNode.status || 'UP' }}</span>
        </div>

        <div class="node-meters dialog-meters">
          <div class="meter-item">
            <div class="mi-head">
              <span>JVM 堆使用率</span>
              <span class="mono">
                {{ selectedNode.heapUsedMb }} / {{ selectedNode.heapMaxMb }} MB
                <strong :class="`txt-${heapTone(nodeHeapPct(selectedNode))}`">{{ nodeHeapPct(selectedNode) }}%</strong>
              </span>
            </div>
            <div class="mi-track">
              <div
                class="mi-fill"
                :class="heapTone(nodeHeapPct(selectedNode))"
                :style="{ width: `${nodeHeapPct(selectedNode)}%` }"
              />
            </div>
          </div>

          <div class="meter-item">
            <div class="mi-head">
              <span>gRPC 长连负载占比</span>
              <span class="mono">
                {{ selectedNode.activeGrpcStreams }} / {{ totalGrpcStreams }} 条
                <strong class="txt-brand">{{ nodeStreamPct(selectedNode) }}%</strong>
              </span>
            </div>
            <div class="mi-track">
              <div class="mi-fill brand" :style="{ width: `${nodeStreamPct(selectedNode)}%` }" />
            </div>
          </div>
        </div>

        <div class="nd-grid mono">
          <div class="nd-cell"><span>地址 / gRPC 端口</span><strong>{{ selectedNode.podIp }}:{{ selectedNode.grpcPort }}</strong></div>
          <div class="nd-cell"><span>活跃 gRPC 长连</span><strong>{{ selectedNode.activeGrpcStreams }} 条</strong></div>
          <div class="nd-cell"><span>托管服务数量</span><strong>{{ selectedNode.serviceCount }} 个</strong></div>
          <div class="nd-cell"><span>健康实例占比</span><strong>{{ selectedNode.healthyInstanceCount }} / {{ selectedNode.instanceCount }}</strong></div>
          <div class="nd-cell"><span>最近心跳时间</span><strong>{{ formatHeartbeat(selectedNode.lastHeartbeatMs) }}</strong></div>
          <div class="nd-cell"><span>连续运行时长</span><strong>{{ formatUptime(selectedNode.uptimeSec) }}</strong></div>
        </div>
      </div>
    </el-dialog>

    <!-- 新建命名空间弹窗 -->
    <el-dialog
      v-model="nsVisible"
      title="新建命名空间"
      width="440px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="nsForm" label-position="top">
        <el-form-item label="命名空间标识（如 staging / dev）">
          <el-input v-model="nsForm.namespaceId" placeholder="小写字母、数字与短横线" />
        </el-form-item>
        <el-form-item label="显示名称">
          <el-input v-model="nsForm.namespaceName" placeholder="例如：预发环境" />
        </el-form-item>
        <el-form-item label="说明（可选）">
          <el-input v-model="nsForm.description" type="textarea" :rows="2" placeholder="描述该空间用途" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nsVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingNs" @click="submitCreateNs">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import {
  ArrowRight,
  Clock,
  Collection,
  Cpu,
  Document,
  Grid,
  Lock,
  Monitor,
  Plus,
  Refresh,
  Setting,
  Share,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type AuditLogItem,
  type ClusterNodeItem,
  type NamespaceItem,
  type OverviewMetrics,
} from '../api/registry'
import type { NavTab } from './CommandPalette.vue'

const props = defineProps<{
  data: OverviewMetrics | null
  namespaces: NamespaceItem[]
  canWrite: boolean
  refreshTick?: number
}>()

const emit = defineEmits<{
  (e: 'refresh'): void
  (
    e: 'navigate',
    payload: {
      tab: NavTab
      namespaceId?: string
      filter?: string
      subTab?: string
      createConfig?: boolean
    }
  ): void
}>()

const RING_CIRCUMFERENCE = 2 * Math.PI * 33
const STREAM_PALETTE = ['#3a5bf8', '#0891b2', '#7c3aed', '#16a34a', '#d97706', '#0284c7']

const nodeDialogVisible = ref(false)
const selectedNodeId = ref('')
const selectedNode = computed<ClusterNodeItem | null>(() => {
  if (!selectedNodeId.value) return null
  return clusterNodesList.value.find((n) => n.nodeId === selectedNodeId.value) || null
})
const nsVisible = ref(false)
const savingNs = ref(false)
const nsForm = reactive({ namespaceId: '', namespaceName: '', description: '' })

const loadingAudits = ref(false)
const recentAudits = ref<AuditLogItem[]>([])

const abnormalServices = computed(() => props.data?.abnormalServiceCount ?? 0)
const unhealthyFrontends = computed(() =>
  Math.max(0, (props.data?.frontendAppCount ?? 0) - (props.data?.frontendHealthyCount ?? 0))
)
const unhealthyAi = computed(() => {
  if (props.data?.aiHealthyCount === undefined) return 0
  return Math.max(0, (props.data?.aiAssetCount ?? 0) - (props.data?.aiHealthyCount ?? 0))
})
const abnormalTotal = computed(() => abnormalServices.value + unhealthyFrontends.value + unhealthyAi.value)

const overallHealthPct = computed(() => {
  const instTotal = props.data?.instanceCount ?? 0
  const instHealthy = props.data?.healthyInstanceCount ?? 0
  const feTotal = props.data?.frontendAppCount ?? 0
  const feHealthy = props.data?.frontendHealthyCount ?? 0
  const aiTotal = props.data?.aiAssetCount ?? 0
  const aiHealthy = props.data?.aiHealthyCount ?? aiTotal
  const total = instTotal + feTotal + aiTotal
  if (total <= 0) {
    return abnormalServices.value > 0 ? 0 : 100
  }
  const healthy = Math.min(total, Math.max(0, instHealthy + feHealthy + aiHealthy))
  return Math.round((healthy / total) * 100)
})

const healthTone = computed(() => {
  if (overallHealthPct.value >= 98 && abnormalTotal.value === 0) return 'ok'
  if (overallHealthPct.value >= 80) return 'warn'
  return 'err'
})

const ringDashOffset = computed(() => {
  const ratio = Math.max(0, Math.min(100, overallHealthPct.value)) / 100
  return RING_CIRCUMFERENCE * (1 - ratio)
})

const clusterNodesList = computed(() => props.data?.clusterNodes ?? [])

const clusterModeLabel = computed(() => {
  if (props.data?.clusterMode === 'STANDALONE') return '单节点模式'
  const cnt = props.data?.clusterNodeCount ?? (clusterNodesList.value.length || 1)
  return `${cnt} 节点高可用集群`
})

const instanceHealthPct = computed(() => {
  const total = props.data?.instanceCount ?? 0
  if (total <= 0) return abnormalServices.value > 0 ? 0 : 100
  return Math.min(100, Math.round(((props.data?.healthyInstanceCount ?? 0) / total) * 100))
})

const plainConfigCount = computed(() =>
  Math.max(0, (props.data?.configCount ?? 0) - (props.data?.encryptedConfigCount ?? 0))
)

const encryptedConfigPct = computed(() => {
  const total = props.data?.configCount ?? 0
  if (total <= 0) return 0
  return Math.min(100, Math.round(((props.data?.encryptedConfigCount ?? 0) / total) * 100))
})

const configEncryptedWidth = computed(() => {
  const total = props.data?.configCount ?? 0
  if (total <= 0) return 0
  return encryptedConfigPct.value
})

const configPlainWidth = computed(() => {
  const total = props.data?.configCount ?? 0
  if (total <= 0) return 0
  return Math.max(0, 100 - configEncryptedWidth.value)
})

const totalAppAiCount = computed(() => (props.data?.frontendAppCount ?? 0) + (props.data?.aiAssetCount ?? 0))

const frontendSharePct = computed(() => {
  if (totalAppAiCount.value <= 0) return 0
  return Math.round(((props.data?.frontendAppCount ?? 0) / totalAppAiCount.value) * 100)
})

const aiSharePct = computed(() => {
  if (totalAppAiCount.value <= 0) return 0
  return Math.max(0, 100 - frontendSharePct.value)
})

const totalGrpcStreams = computed(() => {
  if (props.data?.clusterTotalGrpcStreams !== undefined && props.data?.clusterTotalGrpcStreams !== null) {
    return props.data.clusterTotalGrpcStreams
  }
  const summed = clusterNodesList.value.reduce((acc, n) => acc + (n.activeGrpcStreams || 0), 0)
  return summed || props.data?.activeWsSessions || 0
})

const clusterHeapUsedMb = computed(() =>
  clusterNodesList.value.reduce((acc, n) => acc + (n.heapUsedMb || 0), 0)
)
const clusterHeapMaxMb = computed(() =>
  clusterNodesList.value.reduce((acc, n) => acc + (n.heapMaxMb || 0), 0)
)

const nodeStreamSegments = computed(() => {
  const nodes = clusterNodesList.value
  const total = nodes.reduce((acc, n) => acc + (n.activeGrpcStreams || 0), 0)
  if (!nodes.length || total <= 0) return []
  return nodes
    .filter((n) => (n.activeGrpcStreams || 0) > 0)
    .map((n, idx) => {
      const pct = (n.activeGrpcStreams / total) * 100
      return {
        nodeId: n.nodeId,
        streams: n.activeGrpcStreams,
        pct,
        pctLabel: Math.round(pct),
        color: STREAM_PALETTE[idx % STREAM_PALETTE.length],
      }
    })
})

const maxNsAssets = computed(() => {
  let max = 1
  for (const ns of props.namespaces) {
    const sum = (ns.serviceCount || 0) + (ns.configCount || 0)
    if (sum > max) max = sum
  }
  return max
})

const protectThresholdPct = computed(() => {
  const val = props.data?.defaultProtectThreshold ?? 0
  return Math.round(val > 1 ? val : val * 100)
})

function fmt(n?: number) {
  return n === undefined || n === null ? '0' : String(n)
}

function formatUptime(sec: number) {
  if (!sec || sec < 60) return `${sec || 0} 秒`
  if (sec < 3600) return `${Math.floor(sec / 60)} 分钟`
  if (sec < 86400) return `${Math.floor(sec / 3600)} 小时 ${Math.floor((sec % 3600) / 60)} 分`
  return `${Math.floor(sec / 86400)} 天 ${Math.floor((sec % 86400) / 3600)} 小时`
}

function formatHeartbeat(ms?: number) {
  if (!ms) return '刚刚'
  const diffSec = Math.max(0, Math.floor((Date.now() - ms) / 1000))
  if (diffSec <= 5) return '刚刚'
  if (diffSec < 60) return `${diffSec} 秒前`
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`
  return `${Math.floor(diffSec / 3600)} 小时前`
}

function nodeHeapPct(node: ClusterNodeItem) {
  if (!node.heapMaxMb) return 0
  return Math.min(100, Math.round((node.heapUsedMb / node.heapMaxMb) * 100))
}

function heapTone(pct: number) {
  if (pct > 85) return 'err'
  if (pct >= 70) return 'warn'
  return 'ok'
}

function nodeStreamPct(node: ClusterNodeItem) {
  const total = totalGrpcStreams.value
  if (total <= 0) return 0
  return Math.min(100, Math.round(((node.activeGrpcStreams || 0) / total) * 100))
}

function nsEnvTone(id: string) {
  const lower = (id || '').toLowerCase()
  if (lower === 'prod' || lower === 'production') return 'green'
  if (lower === 'public' || lower === 'default') return 'blue'
  if (['dev', 'staging', 'stage', 'test', 'uat', 'pre'].includes(lower)) return 'amber'
  return 'violet'
}

function nsBarWidths(ns: NamespaceItem) {
  const svc = Math.max(0, ns.serviceCount || 0)
  const cfg = Math.max(0, ns.configCount || 0)
  const sum = svc + cfg
  if (sum <= 0) return { svc: 0, cfg: 0 }
  const totalPct = Math.min(100, Math.round((sum / maxNsAssets.value) * 100))
  const svcPct = svc > 0 ? Math.max(2, Math.round((svc / sum) * totalPct)) : 0
  const cfgPct = cfg > 0 ? Math.max(0, totalPct - svcPct) : 0
  return { svc: Math.min(100, svcPct), cfg: Math.min(100 - Math.min(100, svcPct), cfgPct) }
}

function riskDotClass(level?: string) {
  const lv = (level || '').toUpperCase()
  if (lv === 'HIGH' || lv === 'CRITICAL') return 'err'
  if (lv === 'MEDIUM' || lv === 'WARN') return 'warn'
  return 'ok'
}

const AUDIT_ACTION_MAP: Record<string, string> = {
  PUBLISH_CONFIG: '发布配置',
  CONFIG_PUBLISH: '发布配置',
  DELETE_CONFIG: '删除配置',
  CONFIG_DELETE: '删除配置',
  ROLLBACK_CONFIG: '回滚配置',
  CONFIG_ROLLBACK: '回滚配置',
  PUBLISH_GRAY: '发布灰度配置',
  PROMOTE_GRAY: '灰度转全量',
  STOP_GRAY: '停止灰度',
  BATCH_IMPORT_CONFIG: '批量导入配置',
  CLONE_CONFIG: '克隆配置',
  LOGIN: '登录认证',
  AUTH_LOGIN: '登录认证',
  INTEGRATION_LOGIN: '应用集成登录',
  LOGOUT: '退出登录',
  CHANGE_PASSWORD: '修改密码',
  CREATE_NAMESPACE: '新建命名空间',
  DELETE_NAMESPACE: '删除命名空间',
  GOVERN_INSTANCE: '治理服务实例',
  BATCH_GOVERN_INSTANCE: '批量治理实例',
  EVICT_INSTANCE: '摘除服务实例',
  UPDATE_THRESHOLD: '更新保护阈值',
  SAVE_FLAG: '更新特性开关',
  DELETE_FLAG: '删除特性开关',
  SAVE_TRAFFIC_POLICY: '更新流量策略',
  DELETE_TRAFFIC_POLICY: '删除流量策略',
  UPSERT_FRONTEND_APP: '更新前端应用',
  TOGGLE_FRONTEND_APP: '启停前端应用',
  DELETE_FRONTEND_APP: '删除前端应用',
  SAVE_AI_ASSET: '更新 AI 资产',
  DELETE_AI_ASSET: '删除 AI 资产',
  CREATE_USER: '新增控制台用户',
  UPDATE_USER: '更新控制台用户',
  RESET_PASSWORD: '重置用户密码',
  REVOKE_SESSION: '吊销用户会话',
  DELETE_USER: '删除控制台用户',
  CREATE_INTEGRATION: '新增集成应用',
  UPDATE_INTEGRATION: '更新集成应用',
  ROTATE_SECRET: '轮换集成密钥',
  DELETE_INTEGRATION: '删除集成应用',
}

function formatAuditAction(action?: string) {
  if (!action) return '控制面操作'
  const key = action.trim().toUpperCase()
  return AUDIT_ACTION_MAP[key] || action
}

function formatRelativeTime(raw?: string) {
  if (!raw) return '-'
  const normalized = String(raw).replace('T', ' ').slice(0, 19)
  const parsed = Date.parse(raw.includes('T') ? raw : normalized.replace(' ', 'T'))
  if (Number.isNaN(parsed)) return normalized.slice(5, 16)
  const diffSec = Math.max(0, Math.floor((Date.now() - parsed) / 1000))
  if (diffSec < 60) return '刚刚'
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)} 分钟前`
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)} 小时前`
  return normalized.slice(5, 16)
}

function openNodeDetail(node: ClusterNodeItem) {
  selectedNodeId.value = node.nodeId
  nodeDialogVisible.value = true
}

function openCreateNs() {
  nsForm.namespaceId = ''
  nsForm.namespaceName = ''
  nsForm.description = ''
  nsVisible.value = true
}

async function loadRecentAudits() {
  if (!props.canWrite) {
    recentAudits.value = []
    return
  }
  loadingAudits.value = true
  try {
    const list = await registryApi.listAudit('', '', '')
    recentAudits.value = Array.isArray(list) ? list.slice(0, 6) : []
  } catch {
    // 静默兜底，避免影响总览主视图
  } finally {
    loadingAudits.value = false
  }
}

function handleRefresh() {
  emit('refresh')
  if (props.canWrite) {
    loadRecentAudits()
  }
}

async function submitCreateNs() {
  if (!nsForm.namespaceId.trim() || !nsForm.namespaceName.trim()) {
    ElMessage.warning('请填写空间标识与显示名称')
    return
  }
  savingNs.value = true
  try {
    await registryApi.createNamespace({
      namespaceId: nsForm.namespaceId.trim(),
      namespaceName: nsForm.namespaceName.trim(),
      description: nsForm.description.trim(),
    })
    nsVisible.value = false
    ElMessage.success('命名空间已创建')
    emit('refresh')
    if (props.canWrite) loadRecentAudits()
  } catch (e: any) {
    ElMessage.error(e?.message || '创建失败')
  } finally {
    savingNs.value = false
  }
}

async function deleteNs(id: string) {
  try {
    await registryApi.deleteNamespace(id)
    ElMessage.success('命名空间已删除')
    emit('refresh')
    if (props.canWrite) loadRecentAudits()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

watch(
  () => props.canWrite,
  (allowed) => {
    if (allowed) {
      loadRecentAudits()
    } else {
      recentAudits.value = []
    }
  }
)

watch(
  () => props.refreshTick,
  () => {
    if (props.canWrite) loadRecentAudits()
  }
)

onMounted(() => {
  if (props.canWrite) loadRecentAudits()
})
</script>

<style scoped lang="scss">
.overview-wrap {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* ========== Hero 控制面态势卡 ========== */
.hero-card {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 20px 24px;
  border-radius: 16px;
  border: 1px solid var(--reg-line);
  border-left-width: 3px;
  background: var(--reg-surface);
  box-shadow: var(--reg-shadow-subtle);
  overflow: hidden;

  &.is-ok {
    border-left-color: #10b981;
    background:
      radial-gradient(520px 180px at 0% 0%, rgba(16, 185, 129, 0.085), transparent 72%),
      var(--reg-surface);
  }
  &.is-warn {
    border-left-color: #d97706;
    background:
      radial-gradient(520px 180px at 0% 0%, rgba(217, 119, 6, 0.095), transparent 72%),
      var(--reg-surface);
  }
}

.hero-main {
  display: flex;
  align-items: center;
  gap: 18px;
  min-width: 0;
  flex: 1;
}

.health-ring-wrap {
  position: relative;
  width: 72px;
  height: 72px;
  flex-shrink: 0;
}

.health-ring {
  width: 72px;
  height: 72px;
  transform: rotate(-90deg);
}

.ring-track {
  fill: none;
  stroke: #e6ecf5;
  stroke-width: 6.5;
}

.ring-value {
  fill: none;
  stroke-width: 6.5;
  stroke-linecap: round;
  transition: stroke-dashoffset 480ms cubic-bezier(0.16, 1, 0.3, 1), stroke 240ms ease;
  &.ok { stroke: #10b981; }
  &.warn { stroke: #d97706; }
  &.err { stroke: #be2132; }
}

.ring-center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  line-height: 1.05;
}

.ring-num {
  font-size: 16.5px;
  font-weight: 800;
  color: var(--reg-ink);
  small {
    font-size: 10.5px;
    font-weight: 700;
    margin-left: 1px;
  }
  &.ok { color: #047857; }
  &.warn { color: #b45309; }
  &.err { color: #a81b29; }
}

.ring-lbl {
  font-size: 10px;
  font-weight: 600;
  color: var(--reg-ink-mute);
  margin-top: 2px;
}

.hero-info {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.hero-eyebrow {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.hero-node {
  font-size: 12px;
  color: var(--reg-ink-mute);
  max-width: 280px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero-title {
  margin: 0;
  font-size: 19px;
  font-weight: 800;
  letter-spacing: -0.01em;
  color: var(--reg-ink);
  line-height: 1.3;
}

.telemetry-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.telemetry-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
  border-radius: 7px;
  background: var(--reg-sunken);
  border: 1px solid rgba(226, 232, 242, 0.9);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--reg-ink-body);
  white-space: nowrap;
}

.tc-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  &.ok { background: #16a34a; }
  &.err { background: #be2132; }
  &.neutral { background: #64748b; }
}

.hero-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  flex-shrink: 0;
  :deep(.el-button + .el-button) {
    margin-left: 0;
  }
  :deep(.el-button span) {
    display: inline-flex;
    align-items: center;
    gap: 5px;
  }
}

/* ========== 4 卡 Bento KPI ========== */
.kpi-bento {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.kpi-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 17px 18px 15px;
  border-radius: 15px;
  border: 1px solid var(--reg-line);
  background: var(--reg-surface);
  box-shadow: var(--reg-shadow-subtle);
  cursor: pointer;
  text-align: left;
  transition: transform 180ms cubic-bezier(0.16, 1, 0.3, 1),
    border-color 180ms ease,
    box-shadow 180ms ease;

  &:hover {
    transform: translateY(-2px);
    box-shadow: var(--reg-shadow-raised);
    .kpi-arrow {
      transform: translateX(3px);
      color: var(--reg-brand-deep);
    }
    .reg-tile {
      transform: scale(1.06);
    }
  }

  &.tone-green:hover { border-color: rgba(0, 138, 69, 0.34); }
  &.tone-blue:hover { border-color: rgba(43, 69, 197, 0.34); }
  &.tone-cyan:hover { border-color: rgba(0, 105, 120, 0.34); }
  &.tone-violet:hover { border-color: rgba(91, 33, 182, 0.34); }
}

.kpi-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.kpi-head-left {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
  .reg-tile {
    width: 34px;
    height: 34px;
    font-size: 16px;
    border-radius: 10px;
  }
}

.kpi-label {
  font-size: 13px;
  font-weight: 700;
  color: var(--reg-ink-body);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.kpi-head-right {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.kpi-arrow {
  font-size: 14px;
  color: #94a3b8;
  transition: transform 160ms ease, color 160ms ease;
}

.kpi-value {
  font-size: 30px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--reg-ink);
  line-height: 1.1;
  small {
    font-size: 14px;
    font-weight: 600;
    color: var(--reg-ink-mute);
    margin-left: 3px;
  }
}

.kpi-bar-track {
  display: flex;
  height: 6px;
  width: 100%;
  border-radius: 999px;
  background: #e8eef6;
  overflow: hidden;
  gap: 2px;
}

.kpi-bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 320ms cubic-bezier(0.16, 1, 0.3, 1);
  &.green { background: linear-gradient(90deg, #10b981, #059669); }
  &.amber { background: linear-gradient(90deg, #f59e0b, #d97706); }
  &.coral { background: linear-gradient(90deg, #ef4444, #be2132); }
}

.kpi-seg {
  height: 100%;
  transition: width 320ms cubic-bezier(0.16, 1, 0.3, 1);
  &:first-child { border-radius: 999px 0 0 999px; }
  &:last-child { border-radius: 0 999px 999px 0; }
  &:only-child { border-radius: 999px; }
  &.violet { background: #7c3aed; }
  &.blue { background: #3b82f6; }
  &.cyan { background: #0891b2; }
  &.muted { background: #dbe4f0; }
}

.kpi-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--reg-ink-body);
  strong {
    font-family: var(--reg-font-mono);
    font-variant-numeric: tabular-nums;
    font-weight: 700;
  }
}

.txt-mute { color: var(--reg-ink-mute); }
.txt-ok { color: #047857; }
.txt-warn { color: #b45309; }
.txt-err { color: #a81b29; }
.txt-brand { color: var(--reg-brand-deep); }

/* ========== 非对称双栏主工作区 ========== */
.overview-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.28fr) minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.col-main,
.col-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.section-card {
  padding: 18px 20px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.head-left {
  display: flex;
  align-items: center;
  gap: 11px;
  min-width: 0;
  .reg-tile {
    width: 36px;
    height: 36px;
    font-size: 17px;
  }
  h3 {
    margin: 0;
    font-size: 15px;
    font-weight: 700;
    color: var(--reg-ink);
  }
  .hint {
    display: block;
    font-size: 12px;
    color: var(--reg-ink-mute);
    margin-top: 2px;
  }
}

.head-badges {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

/* ========== 集群节点卡片 ========== */
.node-list {
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.node-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: 100%;
  padding: 14px 16px;
  border-radius: 13px;
  border: 1px solid var(--reg-line);
  border-left-width: 3px;
  border-left-color: #cbd5e1;
  background: var(--reg-surface);
  cursor: pointer;
  text-align: left;
  transition: transform 150ms ease, border-color 150ms ease, background-color 150ms ease, box-shadow 150ms ease;

  &:hover {
    transform: translateY(-1px);
    border-color: rgba(43, 69, 197, 0.32);
    border-left-color: var(--reg-brand-accent);
    background: #fafcff;
    box-shadow: var(--reg-shadow-raised);
    .nc-more { color: var(--reg-brand-deep); }
  }

  &.is-self {
    border-left-color: var(--reg-brand-deep);
    background: linear-gradient(90deg, rgba(58, 91, 248, 0.03) 0%, var(--reg-surface) 38%);
  }
}

.nc-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.nc-id-group {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.nc-status-dot {
  position: relative;
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: #16a34a;
  flex-shrink: 0;
  &::after {
    content: '';
    position: absolute;
    inset: -3px;
    border-radius: 999px;
    border: 1.5px solid #16a34a;
    animation: reg-pulse-ring 2.4s cubic-bezier(0.16, 1, 0.3, 1) infinite;
  }
}

.nc-id {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--reg-ink);
  word-break: break-all;
}

.nc-pills {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.mini-pill {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--reg-sunken);
  font-size: 11.5px;
  font-weight: 600;
  color: var(--reg-ink-body);
}

.node-meters {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.meter-item {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.mi-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
  color: var(--reg-ink-mute);
  strong {
    margin-left: 4px;
    font-weight: 700;
  }
}

.mi-track {
  height: 6px;
  border-radius: 999px;
  background: #e7edf6;
  overflow: hidden;
}

.mi-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 320ms cubic-bezier(0.16, 1, 0.3, 1);
  &.ok { background: linear-gradient(90deg, #10b981, #059669); }
  &.warn { background: linear-gradient(90deg, #f59e0b, #d97706); }
  &.err { background: linear-gradient(90deg, #ef4444, #be2132); }
  &.brand { background: linear-gradient(90deg, #3a5bf8, #2b45c5); }
}

.nc-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 9px;
  border-top: 1px dashed var(--reg-line);
  font-size: 12px;
  color: var(--reg-ink-mute);
}

.nc-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  strong { color: var(--reg-ink-body); font-weight: 700; }
  .sep { color: #cbd5e1; }
}

.nc-more {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 12px;
  font-weight: 600;
  color: var(--reg-ink-mute);
  flex-shrink: 0;
  transition: color 140ms ease;
}

/* ========== 近期变更审计动态 ========== */
.audit-placeholder {
  padding: 20px 0;
  text-align: center;
  font-size: 12.5px;
  color: var(--reg-ink-mute);
}

.audit-list {
  display: flex;
  flex-direction: column;
}

.audit-row {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 10px 4px;
  border-bottom: 1px dashed var(--reg-line);
  &:last-child { border-bottom: 0; padding-bottom: 2px; }
  &:first-child { padding-top: 2px; }
}

.audit-dot {
  width: 7.5px;
  height: 7.5px;
  border-radius: 999px;
  flex-shrink: 0;
  &.ok { background: #16a34a; }
  &.warn { background: #d97706; }
  &.err { background: #be2132; border-radius: 2px; transform: rotate(45deg); }
}

.audit-content {
  flex: 1;
  min-width: 0;
}

.audit-line {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.audit-action {
  font-size: 13px;
  font-weight: 700;
  color: var(--reg-ink);
  white-space: nowrap;
}

.audit-target {
  font-size: 12px;
  color: var(--reg-ink-mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.audit-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  font-size: 12px;
}

.audit-op {
  font-weight: 600;
  color: var(--reg-ink-body);
}

.audit-time {
  color: var(--reg-ink-mute);
  min-width: 64px;
  text-align: right;
}

/* ========== 命名空间隔离卡片 ========== */
.ns-legend {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 10px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--reg-ink-mute);
}

.lg-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.lg-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  &.green { background: #10b981; }
  &.blue { background: #3b82f6; }
}

.lg-total {
  margin-left: auto;
  color: var(--reg-ink-mute);
}

.ns-list {
  display: flex;
  flex-direction: column;
  gap: 9px;
}

.ns-card {
  padding: 12px 14px;
  border-radius: 12px;
  border: 1px solid var(--reg-line);
  background: #fafcff;
  transition: border-color 140ms ease, background-color 140ms ease;
  &:hover {
    border-color: rgba(43, 69, 197, 0.28);
    background: var(--reg-surface);
  }
}

.ns-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.ns-identity {
  display: flex;
  align-items: center;
  gap: 9px;
  min-width: 0;
}

.ns-env-dot {
  width: 9px;
  height: 9px;
  border-radius: 999px;
  flex-shrink: 0;
  &.green { background: #10b981; box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.16); }
  &.blue { background: #3b82f6; box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.16); }
  &.amber { background: #d97706; box-shadow: 0 0 0 3px rgba(217, 119, 6, 0.16); }
  &.violet { background: #7c3aed; box-shadow: 0 0 0 3px rgba(124, 58, 237, 0.16); }
}

.ns-names {
  display: flex;
  align-items: baseline;
  gap: 7px;
  min-width: 0;
  flex-wrap: wrap;
}

.ns-name {
  font-size: 13.5px;
  font-weight: 700;
  color: var(--reg-ink);
}

.ns-id {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}

.ns-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
  :deep(.el-button + .el-button) {
    margin-left: 2px;
  }
}

.ns-bar-track {
  display: flex;
  gap: 2px;
  height: 6px;
  margin: 10px 0 8px;
  border-radius: 999px;
  background: #e6ecf5;
  overflow: hidden;
}

.ns-bar-seg {
  height: 100%;
  transition: width 300ms cubic-bezier(0.16, 1, 0.3, 1);
  &:first-child { border-radius: 999px 0 0 999px; }
  &:last-child { border-radius: 0 999px 999px 0; }
  &:only-child { border-radius: 999px; }
  &.green { background: #10b981; }
  &.blue { background: #3b82f6; }
}

.ns-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
}

.ns-counts {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--reg-ink-mute);
  flex-shrink: 0;
  strong { color: var(--reg-ink-body); font-weight: 700; }
  .sep { color: #cbd5e1; }
}

.ns-desc {
  color: var(--reg-ink-mute);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ========== 控制面引擎参数 2×2 网格 ========== */
.spec-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.spec-tile {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 5px;
  padding: 13px 14px;
  border-radius: 12px;
  border: 1px solid var(--reg-line);
  background: var(--reg-sunken);
  text-align: left;
  transition: border-color 140ms ease, background-color 140ms ease, transform 140ms ease;

  &.is-link {
    cursor: pointer;
    &:hover {
      border-color: rgba(43, 69, 197, 0.34);
      background: var(--reg-surface);
      transform: translateY(-1px);
      .st-link { color: var(--reg-brand-deep); }
    }
  }
}

.st-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--reg-ink-mute);
}

.st-value {
  font-size: 20px;
  font-weight: 800;
  color: var(--reg-ink);
  line-height: 1.15;
  small {
    font-size: 12px;
    font-weight: 600;
    color: var(--reg-ink-mute);
  }
}

.st-sub {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
  &.st-link {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    font-weight: 600;
    color: var(--reg-ink-body);
  }
}

/* ========== 节点详情弹窗 ========== */
.node-detail {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.nd-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 12px;
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
}

.nd-id-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13.5px;
  color: var(--reg-ink);
}

.dialog-meters {
  padding: 12px 14px;
  border-radius: 12px;
  border: 1px solid var(--reg-line);
  background: #fafcff;
}

.nd-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.nd-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border-radius: 10px;
  border: 1px solid var(--reg-line);
  background: var(--reg-surface);
  span { font-size: 11.5px; color: var(--reg-ink-mute); }
  strong { font-size: 13px; color: var(--reg-ink); }
}

/* ========== 响应式 ========== */
@media (max-width: 1280px) {
  .kpi-bento {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .overview-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 760px) {
  .hero-card {
    flex-direction: column;
    align-items: flex-start;
  }
  .hero-actions {
    width: 100%;
  }
  .kpi-bento {
    grid-template-columns: 1fr;
  }
  .node-meters,
  .spec-grid,
  .nd-grid {
    grid-template-columns: 1fr;
  }
}
</style>
