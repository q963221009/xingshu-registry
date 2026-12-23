<template>
  <div class="topo-stack">
    <!-- 实时动态流光 · 可交互拓扑画布 -->
    <div class="reg-card topo-shell" :class="{ 'is-fullscreen': isFullscreen }">
      <!-- 单行精简工具栏 -->
      <div class="topo-toolbar">
        <div class="toolbar-filters">
          <div class="seg-group">
            <button class="seg-btn" :class="{ active: viewMode === 'cluster' }" @click="enterClusterMode">星团总览</button>
            <button class="seg-btn" :class="{ active: viewMode === 'ego' }" :disabled="!selectedNodeId" @click="viewMode = 'ego'; nextTickFit()">节点聚焦</button>
            <button class="seg-btn" :class="{ active: viewMode === 'mesh' }" @click="viewMode = 'mesh'; nextTickFit()">全量明细</button>
          </div>

          <el-select
            v-model="searchNodeId"
            filterable
            clearable
            size="small"
            placeholder="定位服务 / 应用 / 配置..."
            style="width: 210px"
            @change="onSearchPick"
          >
            <el-option
              v-for="n in graph?.nodes || []"
              :key="n.id"
              :label="`[${planeMeta(n.plane).label}] ${n.label}`"
              :value="n.id"
            />
          </el-select>

          <div class="breadcrumbs">
            <button class="crumb-btn" :class="{ current: viewMode === 'cluster' && !activeDomainId }" @click="enterClusterMode">
              全域 ({{ graph?.nodeCount ?? 0 }})
            </button>
            <template v-if="activeDomainId">
              <span class="crumb-sep">›</span>
              <button class="crumb-btn" :class="{ current: viewMode === 'domain' }" @click="enterDomain(activeDomainId)">
                {{ domainTitle(activeDomainId) }}
              </button>
            </template>
            <template v-if="selectedNode">
              <span class="crumb-sep">›</span>
              <span class="crumb-now mono">{{ selectedNode.label }}</span>
            </template>
          </div>
        </div>

        <div class="studio-right">
          <button
            v-if="viewMode === 'mesh' || viewMode === 'domain'"
            class="toggle-chip"
            :class="{ active: hideWebShells }"
            title="折叠前端托管壳服务"
            @click="hideWebShells = !hideWebShells; nextTickFit()"
          >
            {{ hideWebShells ? '已折叠壳' : '折叠壳' }}
          </button>
          <button
            class="toggle-chip"
            :class="{ active: flowAnim }"
            @click="flowAnim = !flowAnim"
          >
            {{ flowAnim ? '流光开' : '流光关' }}
          </button>
          <div class="seg-group">
            <button class="seg-btn" :class="{ active: canvasTheme === 'dark' }" @click="canvasTheme = 'dark'">深色</button>
            <button class="seg-btn" :class="{ active: canvasTheme === 'light' }" @click="canvasTheme = 'light'">浅色</button>
          </div>
          <el-button size="small" :loading="loadingGraph" @click="loadGraph(true)">刷新</el-button>
          <el-button size="small" text @click="toggleFullscreen">{{ isFullscreen ? '退出全屏' : '全屏' }}</el-button>
        </div>
      </div>

      <!-- 主画布 + 右侧双标签指挥台 -->
      <div class="topo-split">
        <div
          ref="viewportRef"
          class="topo-viewport"
          :class="[`theme-${canvasTheme}`, { dragging: isDraggingCanvas }]"
          @wheel.prevent="onWheel"
          @mousedown="onCanvasMouseDown"
          @mousemove="onCanvasMouseMove"
          @mouseup="onCanvasMouseUp"
          @mouseleave="onCanvasLeave"
        >
          <!-- 选中连线时顶部悬浮操作条 -->
          <div v-if="selectedEdge" class="edge-ribbon" @mousedown.stop>
            <span class="er-dot" :style="{ background: selectedEdge.color }" />
            <span class="er-title mono">{{ selectedEdge.sourceLabel }} → {{ selectedEdge.targetLabel }}</span>
            <span class="er-pill mono">{{ selectedEdge.badge }}</span>
            <div class="er-actions">
              <el-button v-if="selectedEdge.rawSourceSvc" size="small" type="primary" plain @click="emit('open-service', { serviceName: selectedEdge.rawSourceSvc, namespaceId: activeNs })">
                治理上游
              </el-button>
              <el-button v-if="selectedEdge.rawTargetSvc" size="small" plain @click="emit('open-service', { serviceName: selectedEdge.rawTargetSvc, namespaceId: activeNs })">
                治理下游
              </el-button>
              <button class="er-close" @click="selectedEdge = null">✕</button>
            </div>
          </div>

          <svg
            v-if="renderNodes.length"
            class="topo-svg"
            :width="stageWidth"
            :height="stageHeight"
            :viewBox="`0 0 ${stageWidth} ${stageHeight}`"
            :style="{
              transform: `translate(${panX}px, ${panY}px) scale(${zoom})`,
              transformOrigin: '0 0',
            }"
          >
            <defs>
              <filter id="cardShadowDark" x="-18%" y="-24%" width="136%" height="164%">
                <feDropShadow dx="0" dy="8" stdDeviation="10" flood-color="#020617" flood-opacity="0.58" />
              </filter>
              <filter id="cardShadowLight" x="-18%" y="-24%" width="136%" height="164%">
                <feDropShadow dx="0" dy="5" stdDeviation="8" flood-color="#1e3a8a" flood-opacity="0.09" />
              </filter>
              <filter id="orbGlow" x="-120%" y="-120%" width="340%" height="340%">
                <feGaussianBlur stdDeviation="2.6" result="blur" />
                <feMerge>
                  <feMergeNode in="blur" />
                  <feMergeNode in="SourceGraphic" />
                </feMerge>
              </filter>
              <filter id="heroGlow" x="-30%" y="-35%" width="160%" height="170%">
                <feDropShadow dx="0" dy="0" stdDeviation="10" flood-color="#38bdf8" flood-opacity="0.55" />
              </filter>
              <filter id="dangerGlow" x="-30%" y="-35%" width="160%" height="170%">
                <feDropShadow dx="0" dy="0" stdDeviation="9" flood-color="#f43f5e" flood-opacity="0.6" />
              </filter>
              <marker
                v-for="mk in arrowMarkers"
                :key="mk.id"
                :id="mk.id"
                viewBox="0 0 10 10"
                refX="8.2"
                refY="5"
                markerWidth="5.2"
                markerHeight="5.2"
                orient="auto-start-reverse"
              >
                <path d="M 0 1.4 L 9 5 L 0 8.6 z" :fill="mk.color" />
              </marker>
            </defs>

            <!-- 背景分层导览栏（cluster / domain / mesh） -->
            <g v-if="renderLanes.length">
              <g v-for="(lane, idx) in renderLanes" :key="lane.key">
                <rect
                  :x="lane.x"
                  y="18"
                  :width="lane.width"
                  :height="stageHeight - 36"
                  rx="18"
                  :fill="isDark ? 'rgba(15, 23, 42, 0.44)' : 'rgba(255, 255, 255, 0.62)'"
                  :stroke="isDark ? 'rgba(148, 163, 184, 0.14)' : '#dbe4f0'"
                  stroke-width="1"
                />
                <rect :x="lane.x + 14" y="30" width="4" height="16" rx="2" :fill="lane.accent" />
                <text :x="lane.x + 25" y="42" class="lane-title" :fill="isDark ? '#e2e8f0' : '#1e293b'">
                  {{ idx + 1 }}. {{ lane.title }}
                </text>
                <text :x="lane.x + lane.width - 16" y="42" text-anchor="end" class="lane-count mono" :fill="isDark ? '#94a3b8' : '#64748b'">
                  {{ lane.sub }}
                </text>
              </g>
            </g>

            <!-- Ego 聚焦模式：声呐雷达扩散波纹 -->
            <g v-if="viewMode === 'ego' && egoCenter">
              <circle :cx="egoCenter.x" :cy="egoCenter.y" r="140" fill="none" :stroke="isDark ? 'rgba(56,189,248,0.12)' : 'rgba(43,69,197,0.12)'" stroke-dasharray="6 8" />
              <circle :cx="egoCenter.x" :cy="egoCenter.y" r="240" fill="none" :stroke="isDark ? 'rgba(56,189,248,0.08)' : 'rgba(43,69,197,0.08)'" stroke-dasharray="6 10" />
              <circle v-if="flowAnim" :cx="egoCenter.x" :cy="egoCenter.y" r="46" fill="none" stroke="#38bdf8" stroke-width="2" class="sonar-wave" />
              <circle v-if="flowAnim" :cx="egoCenter.x" :cy="egoCenter.y" r="46" fill="none" stroke="#818cf8" stroke-width="1.5" class="sonar-wave delay" />
            </g>

            <!-- 动态连线层（平滑 Bezier + 真实 animateMotion 能量光球） -->
            <g class="edges-layer">
              <g
                v-for="edge in renderEdges"
                :key="edge.id"
                class="edge-group"
                :style="{ opacity: edge.opacity }"
                @mousedown.stop
                @click="onEdgeClick(edge)"
              >
                <!-- 透明加宽命中区，方便精准点击 -->
                <path :d="edge.d" fill="none" stroke="transparent" stroke-width="14" />
                <!-- 光晕底线 -->
                <path
                  v-if="edge.glow"
                  :d="edge.d"
                  fill="none"
                  :stroke="edge.color"
                  :stroke-width="edge.strokeWidth + 4"
                  stroke-opacity="0.18"
                  stroke-linecap="round"
                />
                <!-- 主线 -->
                <path
                  :id="edge.pathId"
                  :d="edge.d"
                  fill="none"
                  :stroke="edge.color"
                  :stroke-width="edge.strokeWidth"
                  :stroke-dasharray="edge.dashArray"
                  :marker-end="`url(#${edge.markerId})`"
                  stroke-linecap="round"
                />
                <!-- 真实沿路径流动的能量光球 -->
                <template v-if="flowAnim && edge.animated">
                  <circle :r="edge.impacted ? 4.2 : 3.2" :fill="edge.color" filter="url(#orbGlow)">
                    <animateMotion :dur="`${edge.dur}s`" repeatCount="indefinite" :path="edge.d" />
                  </circle>
                  <circle v-if="edge.doubleOrb" :r="2.6" fill="#ffffff" filter="url(#orbGlow)">
                    <animateMotion :dur="`${edge.dur}s`" :begin="`${(edge.dur / 2).toFixed(2)}s`" repeatCount="indefinite" :path="edge.d" />
                  </circle>
                </template>
                <!-- 聚合主干标签 / 真实链路指标胶囊 -->
                <g v-if="edge.label && (edge.showLabel || hoverNodeId === edge.source || hoverNodeId === edge.target || selectedEdge?.id === edge.id)">
                  <rect
                    :x="edge.mx - edge.labelW / 2"
                    :y="edge.my - 10"
                    :width="edge.labelW"
                    height="20"
                    rx="10"
                    :fill="isDark ? '#0b1222' : '#ffffff'"
                    :stroke="edge.color"
                    stroke-width="1.1"
                  />
                  <text :x="edge.mx" :y="edge.my + 3.5" text-anchor="middle" class="edge-pill-txt mono" :fill="isDark ? '#e2e8f0' : edge.color">
                    {{ edge.label }}
                  </text>
                </g>
              </g>
            </g>

            <!-- 节点卡片层 -->
            <g class="nodes-layer">
              <!-- A. 架构星团聚合超节点 -->
              <template v-if="viewMode === 'cluster'">
                <g
                  v-for="card in renderNodes"
                  :key="card.id"
                  class="topo-node"
                  :style="{ opacity: clusterNodeOpacity(card.id) }"
                  @mouseenter="hoverNodeId = card.id"
                  @mouseleave="hoverNodeId = ''"
                  @mousedown.stop
                  @click="onClusterCardClick(card)"
                >
                  <rect
                    :x="card.x"
                    :y="card.y"
                    :width="card.w"
                    :height="card.h"
                    rx="16"
                    :fill="isDark ? (selectedClusterId === card.id ? '#172544' : '#0f172a') : (selectedClusterId === card.id ? '#eef4ff' : '#ffffff')"
                    :stroke="selectedClusterId === card.id ? card.accent : hoverNodeId === card.id ? card.accent : (isDark ? 'rgba(148,163,184,0.28)' : '#d5dfec')"
                    :stroke-width="selectedClusterId === card.id || hoverNodeId === card.id ? 2.2 : 1.2"
                    :filter="isDark ? 'url(#cardShadowDark)' : 'url(#cardShadowLight)'"
                  />
                  <!-- 顶部发光强调条 -->
                  <rect :x="card.x + 16" :y="card.y" :width="card.w - 32" height="3.5" rx="1.75" :fill="card.accent" />
                  <!-- 图标徽章 -->
                  <rect :x="card.x + 14" :y="card.y + 18" width="38" height="38" rx="11" :fill="isDark ? card.darkBg : card.softBg" />
                  <text :x="card.x + 33" :y="card.y + 42" text-anchor="middle" class="cluster-glyph mono" :fill="card.accent">{{ card.glyph }}</text>
                  <!-- 标题与状态 -->
                  <text :x="card.x + 62" :y="card.y + 34" class="cluster-title" :fill="isDark ? '#f8fafc' : '#0f172a'">{{ card.title }}</text>
                  <text :x="card.x + 62" :y="card.y + 52" class="cluster-sub mono" :fill="isDark ? '#94a3b8' : '#64748b'">{{ card.subtitle }}</text>
                  <!-- 健康进度条 -->
                  <rect :x="card.x + 14" :y="card.y + card.h - 18" :width="card.w - 68" height="6" rx="3" :fill="isDark ? 'rgba(148,163,184,0.18)' : '#e2e8f0'" />
                  <rect
                    :x="card.x + 14"
                    :y="card.y + card.h - 18"
                    :width="Math.max(8, Math.round(((card.w - 68) * card.healthPct) / 100))"
                    height="6"
                    rx="3"
                    :fill="card.healthPct >= 95 ? '#10b981' : card.healthPct >= 60 ? '#f59e0b' : '#f43f5e'"
                  />
                  <text :x="card.x + card.w - 14" :y="card.y + card.h - 11.5" text-anchor="end" class="cluster-pct mono" :fill="isDark ? '#e2e8f0' : '#334155'">
                    {{ card.healthPct }}%
                  </text>
                  <!-- 右上角钻取提示 -->
                  <text :x="card.x + card.w - 14" :y="card.y + 29" text-anchor="end" class="drill-cue" :fill="card.accent">
                    钻取 ›
                  </text>
                </g>
              </template>

              <!-- B. 实体节点卡片（domain / ego / mesh） -->
              <template v-else>
                <g
                  v-for="node in renderNodes"
                  :key="node.id"
                  class="topo-node"
                  :style="{ opacity: entityNodeOpacity(node.id) }"
                  @mouseenter="onNodeEnter(node, $event)"
                  @mousemove="onNodeMove($event)"
                  @mouseleave="hoverNodeId = ''"
                  @mousedown.stop="onNodeMouseDown(node, $event)"
                  @click.stop="onEntityNodeClick(node)"
                >
                  <rect
                    :x="node.x"
                    :y="node.y"
                    :width="node.w"
                    :height="node.h"
                    rx="12"
                    :fill="entityCardFill(node)"
                    :stroke="entityCardStroke(node)"
                    :stroke-width="entityCardStrokeWidth(node)"
                    :filter="entityFilter(node)"
                  />
                  <rect :x="node.x" :y="node.y + 10" width="4.5" :height="node.h - 20" rx="2.2" :fill="planeMeta(node.plane).color" />
                  <rect :x="node.x + 12" :y="node.y + 15" width="28" height="28" rx="8" :fill="isDark ? planeMeta(node.plane).darkBg : planeMeta(node.plane).softBg" />
                  <text :x="node.x + 26" :y="node.y + 33" text-anchor="middle" class="plane-glyph mono" :fill="planeMeta(node.plane).color">
                    {{ planeMeta(node.plane).glyph }}
                  </text>
                  <text :x="node.x + 48" :y="node.y + 25" class="node-title" :fill="isDark ? '#f1f5f9' : '#0f172a'">
                    {{ trimLabel(node.label, 16) }}
                  </text>
                  <template v-if="node.health === 'HEALTHY' || node.health === 'ACTIVE'">
                    <circle v-if="flowAnim" :cx="node.x + 53" :cy="node.y + 42" r="3.5" fill="#10b981" class="health-pulse" />
                    <circle :cx="node.x + 53" :cy="node.y + 42" r="3.2" fill="#10b981" />
                  </template>
                  <circle v-else-if="node.health === 'DEGRADED'" :cx="node.x + 53" :cy="node.y + 42" r="3.4" fill="#f59e0b" />
                  <polygon
                    v-else
                    :points="`${node.x + 53},${node.y + 38} ${node.x + 57},${node.y + 42} ${node.x + 53},${node.y + 46} ${node.x + 49},${node.y + 42}`"
                    fill="#f43f5e"
                  />
                  <text :x="node.x + 62" :y="node.y + 45.5" class="node-sub mono" :fill="isDark ? '#94a3b8' : '#64748b'">
                    {{ formatNodeMeta(node) }}
                  </text>
                  <g v-if="impactTag(node.id)">
                    <rect :x="node.x + node.w - 38" :y="node.y - 8" width="34" height="16" rx="8" :fill="impactTag(node.id)!.bg" />
                    <text :x="node.x + node.w - 21" :y="node.y + 3.5" text-anchor="middle" class="impact-tag-txt">
                      {{ impactTag(node.id)!.text }}
                    </text>
                  </g>
                </g>
              </template>
            </g>
          </svg>

          <el-empty v-else description="当前命名空间暂无拓扑节点" :image-size="60" style="margin-top: 120px" />

          <!-- 左下角缩放 HUD -->
          <div class="hud-zoom" @mousedown.stop>
            <button title="缩小" @click="adjustZoom(-0.15)">−</button>
            <span class="mono">{{ Math.round(zoom * 100) }}%</span>
            <button title="放大" @click="adjustZoom(0.15)">+</button>
            <span class="hud-sep" />
            <button title="自适应居中" @click="fitView">Fit</button>
          </div>

          <!-- 右下角图例 -->
          <div class="hud-legend" @mousedown.stop>
            <span class="lg-item"><i class="lg-line solid-blue" />调用/依赖</span>
            <span class="lg-item"><i class="lg-line flow-cyan" />真实链路 TRACE</span>
            <span class="lg-item"><i class="lg-line solid-violet" />治理/策略</span>
            <span class="lg-item"><i class="lg-line dash-amber" />配置监听</span>
            <span class="lg-item"><i class="lg-line flow-red" />爆炸波及</span>
          </div>

          <!-- 悬停提示 -->
          <div v-if="hoveredEntity" class="topo-tooltip" :style="{ left: `${tooltipX}px`, top: `${tooltipY}px` }">
            <div class="tt-head">
              <span class="tt-badge" :style="{ background: planeMeta(hoveredEntity.plane).color }">{{ planeMeta(hoveredEntity.plane).label }}</span>
              <span class="tt-health mono" :class="hoveredEntity.health.toLowerCase()">{{ hoveredEntity.health }}</span>
            </div>
            <div class="tt-title mono">{{ hoveredEntity.label }}</div>
            <div class="tt-hint">点击打开实时治理与爆炸半径 · 全量图可拖拽排布</div>
          </div>
        </div>

        <!-- 右侧：实时控制与爆炸半径双标签指挥台（零页面跳转） -->
        <aside class="blast-panel">
          <div class="deck-tabs">
            <button class="deck-tab" :class="{ active: deckTab === 'govern' }" @click="deckTab = 'govern'">实时治理</button>
            <button class="deck-tab" :class="{ active: deckTab === 'blast' }" @click="deckTab = 'blast'">
              爆炸半径 <em v-if="blast" class="mono">{{ blast.riskScore }}</em>
            </button>
          </div>

          <!-- TAB 1: 实时治理指挥台 -->
          <template v-if="deckTab === 'govern'">
            <!-- A. 选中架构星团卡片 -->
            <template v-if="selectedCluster && !selectedNode">
              <div class="deck-hero">
                <div class="dh-title">{{ selectedCluster.title }}</div>
                <div class="dh-sub mono">{{ selectedCluster.subtitle }}</div>
                <el-button size="small" type="primary" style="margin-top: 8px; width: 100%" @click="enterDomain(selectedCluster.domainId)">
                  进入该星团钻取明细 ›
                </el-button>
              </div>
              <el-input v-model="memberFilter" size="small" clearable placeholder="筛选成员节点..." />
              <div class="member-list">
                <button
                  v-for="m in filteredClusterMembers"
                  :key="m.id"
                  class="member-item"
                  @click="focusEntityEgo(m)"
                >
                  <i class="m-dot" :class="m.health.toLowerCase()" />
                  <span class="m-name mono">{{ m.label }}</span>
                  <span class="m-meta mono">{{ formatNodeMeta(m) }}</span>
                </button>
              </div>
            </template>

            <!-- B. 选中具体实体节点 -->
            <template v-else-if="selectedNode">
              <div class="deck-hero">
                <div class="dh-row">
                  <span class="tt-badge" :style="{ background: planeMeta(selectedNode.plane).color }">{{ planeMeta(selectedNode.plane).label }}</span>
                  <span class="reg-pill mono" :class="selectedNode.health === 'HEALTHY' || selectedNode.health === 'ACTIVE' ? 'ok' : selectedNode.health === 'DEGRADED' ? 'amber' : 'err'">
                    {{ selectedNode.health }}
                  </span>
                </div>
                <div class="dh-title mono" style="margin-top: 6px">{{ selectedNode.label }}</div>
                <div class="dh-actions">
                  <el-button size="small" @click="viewMode = 'ego'; nextTickFit()">聚焦雷达</el-button>
                  <el-button size="small" type="primary" plain :loading="simulating" @click="runBlastAndTab">爆炸半径</el-button>
                </div>
              </div>

              <!-- SERVICE: 实时实例列表 + 一键打开对象中心抽屉 -->
              <template v-if="selectedNode.plane === 'SERVICE'">
                <div class="quick-bar">
                  <el-button size="small" type="primary" @click="emit('open-service', { serviceName: selectedNode.label, namespaceId: activeNs })">打开治理抽屉</el-button>
                  <el-button v-if="canWrite" size="small" plain @click="openQuickPolicy(selectedNode.label)">+ 路由策略</el-button>
                </div>
                <div class="sec-t">在线实例 ({{ nodeInstances.length }})</div>
                <div v-if="loadingDetail" class="cell-sub">正在加载实时实例...</div>
                <div v-else-if="!nodeInstances.length" class="cell-sub">当前暂无注册实例</div>
                <div v-else class="inst-list">
                  <div v-for="inst in nodeInstances" :key="inst.instanceId" class="inst-card">
                    <div class="ic-top">
                      <span class="mono ic-addr">{{ inst.ip }}:{{ inst.port }}</span>
                      <span class="reg-pill mono" :class="inst.enabled && inst.healthy ? 'ok' : 'err'" style="height: 18px; font-size: 10px">
                        {{ inst.enabled ? (inst.healthy ? 'ONLINE' : 'UNHEALTHY') : 'DRAINED' }}
                      </span>
                    </div>
                    <div class="ic-bot" v-if="canWrite">
                      <span class="mono" style="font-size: 11px; color: var(--reg-ink-mute)">权重</span>
                      <el-input-number
                        :model-value="inst.weight"
                        size="small"
                        :min="0"
                        :max="100"
                        :step="1"
                        controls-position="right"
                        style="width: 78px"
                        @change="(val: number | undefined) => doSetWeight(inst, val ?? 1)"
                      />
                      <el-button
                        size="small"
                        :type="inst.enabled ? 'warning' : 'success'"
                        link
                        @click="doToggleInstance(inst)"
                      >
                        {{ inst.enabled ? '摘流' : '恢复' }}
                      </el-button>
                    </div>
                  </div>
                </div>
              </template>

              <!-- FRONTEND: 协议探活 + 启停 -->
              <template v-else-if="selectedNode.plane === 'FRONTEND'">
                <div class="kv-box mono">
                  <div>版本：{{ selectedNode.meta?.version || '-' }}</div>
                  <div>延迟：{{ selectedNode.meta?.latencyMs ?? 0 }} ms</div>
                </div>
                <div class="quick-bar">
                  <el-button size="small" type="primary" :loading="probing" @click="doProbeFrontend">立即探活</el-button>
                  <el-button v-if="canWrite" size="small" plain @click="doToggleFrontend(selectedNode.health !== 'DOWN')">
                    {{ selectedNode.health === 'DOWN' ? '启用应用' : '停用应用' }}
                  </el-button>
                </div>
              </template>

              <!-- AI_ASSET: 协议探活 -->
              <template v-else-if="selectedNode.plane === 'AI_ASSET'">
                <div class="kv-box mono">
                  <div>协议：{{ selectedNode.meta?.protocol || selectedNode.subType }}</div>
                  <div>风险级：{{ selectedNode.meta?.riskTier || '-' }} · Tools：{{ selectedNode.meta?.toolCount ?? 0 }}</div>
                </div>
                <el-button size="small" type="primary" :loading="probing" @click="doProbeAi">执行 MCP / A2A 协议探活</el-button>
              </template>

              <!-- CONFIG: 监听 MD5 一致性 + 脱敏预览 -->
              <template v-else-if="selectedNode.plane === 'CONFIG'">
                <div class="kv-box mono">
                  <div>版本：v{{ selectedNode.meta?.revision ?? 1 }} · {{ selectedNode.meta?.encrypted ? 'ML-KEM-768 加密' : '明文' }}</div>
                  <div>监听同步：{{ configWatchers?.syncedCount ?? 0 }}/{{ configWatchers?.totalWatchers ?? 0 }} (漂移 {{ configWatchers?.driftedCount ?? 0 }})</div>
                </div>
                <el-button size="small" type="primary" plain @click="openConfigPreview">脱敏预览配置原文</el-button>
                <div v-if="configWatchers?.watchers?.length" class="inst-list" style="margin-top: 8px">
                  <div v-for="w in configWatchers.watchers" :key="w.sessionId" class="inst-card">
                    <div class="ic-top">
                      <span class="mono" style="font-size: 11px">{{ w.serviceName }} · {{ w.clientIp }}</span>
                      <span class="reg-pill mono" :class="w.syncState === 'SYNCED' ? 'ok' : 'err'" style="height: 18px; font-size: 10px">{{ w.syncState }}</span>
                    </div>
                  </div>
                </div>
              </template>

              <!-- FLAG: 实时求值沙箱 -->
              <template v-else-if="selectedNode.plane === 'FLAG'">
                <div class="kv-box mono">放量比例：{{ selectedNode.meta?.rolloutPercent ?? 0 }}%</div>
                <div style="display: flex; gap: 6px">
                  <el-input v-model="flagTargetKey" size="small" placeholder="targetingKey" />
                  <el-button size="small" type="primary" @click="doEvalFlag">求值</el-button>
                </div>
                <pre v-if="flagEvalRes" class="mini-pre mono">{{ JSON.stringify(flagEvalRes, null, 2) }}</pre>
              </template>
            </template>

            <div v-else class="blast-empty">
              <div class="empty-orb">◎</div>
              <div class="empty-title">点击星团钻取 · 点击节点治理</div>
              <div class="empty-desc">
                默认聚合为无交叉业务域星团，彻底告别蜘蛛网；点击任意节点即可直接摘流、调权、探活、下发路由策略或发起演练。
              </div>
            </div>
          </template>

          <!-- TAB 2: 爆炸半径雷达 -->
          <template v-else>
            <template v-if="blast">
              <div class="risk-hero">
                <svg viewBox="0 0 88 88" class="risk-ring">
                  <circle cx="44" cy="44" r="36" fill="none" stroke="#e2e8f2" stroke-width="8" />
                  <circle
                    cx="44"
                    cy="44"
                    r="36"
                    fill="none"
                    :stroke="riskRingColor(blast.riskLevel)"
                    stroke-width="8"
                    stroke-linecap="round"
                    :stroke-dasharray="ringCircumference"
                    :stroke-dashoffset="riskOffset(blast.riskScore)"
                    transform="rotate(-90 44 44)"
                    style="transition: stroke-dashoffset 450ms cubic-bezier(0.16, 1, 0.3, 1)"
                  />
                  <text x="44" y="42" text-anchor="middle" class="ring-num mono">{{ blast.riskScore }}</text>
                  <text x="44" y="56" text-anchor="middle" class="ring-sub">风险分</text>
                </svg>
                <div class="risk-info">
                  <span class="reg-pill mono" :class="riskTone(blast.riskLevel)">{{ blast.riskLevel }}</span>
                  <div class="blast-target mono" style="margin-top: 6px">{{ blast.targetNodeId }}</div>
                </div>
              </div>

              <div class="blast-kpis">
                <div class="b-kpi"><span class="b-num mono">{{ blast.impactedServiceCount }}</span><span class="b-lbl">波及微服务</span></div>
                <div class="b-kpi"><span class="b-num mono">{{ blast.impactedFrontendCount }}</span><span class="b-lbl">波及前端端</span></div>
                <div class="b-kpi"><span class="b-num mono">{{ blast.impactedAiAssetCount }}</span><span class="b-lbl">波及 AI/MCP</span></div>
                <div class="b-kpi"><span class="b-num mono">{{ blast.impactedInstanceCount }}</span><span class="b-lbl">受影响实例</span></div>
              </div>

              <div class="blast-sec">
                <div class="sec-t">直接影响 ({{ blast.directlyImpacted.length }})</div>
                <div class="node-chips">
                  <button v-for="n in blast.directlyImpacted" :key="n.id" class="chip-btn err mono" @click="focusEntityEgo(n)">{{ n.id }}</button>
                  <span v-if="!blast.directlyImpacted.length" class="cell-sub">无直接上游消费者</span>
                </div>
              </div>

              <div class="blast-sec">
                <div class="sec-t">级联影响 ({{ blast.transitivelyImpacted.length }})</div>
                <div class="node-chips">
                  <button v-for="n in blast.transitivelyImpacted" :key="n.id" class="chip-btn warn mono" @click="focusEntityEgo(n)">{{ n.id }}</button>
                  <span v-if="!blast.transitivelyImpacted.length" class="cell-sub">无二级级联影响</span>
                </div>
              </div>

              <div class="blast-sec">
                <div class="sec-t">SRE 变更防护建议</div>
                <div class="rec-cards">
                  <div v-for="(r, idx) in blast.recommendations" :key="idx" class="rec-card">{{ r }}</div>
                </div>
              </div>
            </template>
            <div v-else class="blast-empty">
              <div class="empty-orb">⚡</div>
              <div class="empty-title">尚未推演爆炸半径</div>
              <div class="empty-desc">先选中任意微服务/配置/AI 节点，然后点击「推演爆炸半径」查看直接与级联波及面。</div>
            </div>
          </template>
        </aside>
      </div>
    </div>

    <!-- 居中模态框：快捷路由策略 -->
    <el-dialog v-model="policyDlg" title="快捷下发泳道路由策略" width="520px" align-center append-to-body destroy-on-close class="dwl-center-dialog">
      <el-form :model="policyForm" label-position="top">
        <el-form-item label="目标服务"><el-input v-model="policyForm.serviceName" class="mono" /></el-form-item>
        <el-form-item label="策略编码"><el-input v-model="policyForm.policyCode" class="mono" /></el-form-item>
        <el-form-item label="规则 JSON"><el-input v-model="policyForm.specJson" type="textarea" :rows="3" class="mono" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="policyDlg = false">取消</el-button>
        <el-button type="primary" @click="submitQuickPolicy">发布并刷新拓扑</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：配置脱敏预览 -->
    <el-dialog v-model="cfgPreviewDlg" :title="`配置脱敏预览 · ${selectedNode?.label || ''}`" width="720px" align-center append-to-body destroy-on-close class="dwl-center-dialog">
      <pre class="ce-pre mono">{{ cfgPreviewText }}</pre>
      <template #footer><el-button @click="cfgPreviewDlg = false">关闭</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type BlastRadiusReport,
  type ConfigWatchersResp,
  type InstanceItem,
  type NamespaceItem,
  type TopologyGraph,
  type TopologyNode,
} from '../api/registry'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  canWrite?: boolean
}>()
const emit = defineEmits<{
  (e: 'update:globalNs', v: string): void
  (e: 'open-service', payload: { serviceName: string; namespaceId: string }): void
}>()

const canWrite = computed(() => Boolean(props.canWrite))
const activeNs = computed(() => props.globalNs || 'prod')

const graph = ref<TopologyGraph | null>(null)
const loadingGraph = ref(false)

// 三级渐进视图：cluster(默认无蜘蛛网) | domain(域钻取) | ego(单节点聚焦雷达) | mesh(全量明细可拖拽)
const viewMode = ref<'cluster' | 'domain' | 'ego' | 'mesh'>('cluster')
const activeDomainId = ref('')
const selectedClusterId = ref('')
const selectedNodeId = ref('')
const searchNodeId = ref('')
const selectedEdge = ref<any>(null)

const canvasTheme = ref<'dark' | 'light'>('dark')
const isDark = computed(() => canvasTheme.value === 'dark')
const flowAnim = ref(true)
const hideWebShells = ref(true)
const isFullscreen = ref(false)
const liveSync = ref(true)
const lastSyncLabel = ref('刚刚')
let syncTimer: number | undefined

const deckTab = ref<'govern' | 'blast'>('govern')
const memberFilter = ref('')
const blast = ref<BlastRadiusReport | null>(null)
const simulating = ref(false)

// 节点详情实时治理状态
const loadingDetail = ref(false)
const nodeInstances = ref<InstanceItem[]>([])
const configWatchers = ref<ConfigWatchersResp | null>(null)
const probing = ref(false)
const flagTargetKey = ref('tenant-vip01')
const flagEvalRes = ref<any>(null)
const cfgPreviewDlg = ref(false)
const cfgPreviewText = ref('')

// 快捷操作弹窗
const policyDlg = ref(false)
const policyForm = reactive({ serviceName: '', policyCode: '', specJson: '{"targetLane":"canary","headerName":"x-xingshu-lane","headerValue":"canary"}' })

// 缩放与平移 + 单节点拖拽
const viewportRef = ref<HTMLDivElement | null>(null)
const zoom = ref(0.95)
const panX = ref(16)
const panY = ref(14)
const isDraggingCanvas = ref(false)
const draggedOffsets = reactive<Record<string, { dx: number; dy: number }>>({})
let dragMode: 'none' | 'canvas' | 'node' = 'none'
let dragNodeId = ''
let dragStartX = 0
let dragStartY = 0
let originX = 0
let originY = 0

const hoverNodeId = ref('')
const tooltipX = ref(0)
const tooltipY = ref(0)

const planeMetaMap: Record<string, { label: string; glyph: string; color: string; softBg: string; darkBg: string }> = {
  FRONTEND: { label: '前端', glyph: 'UI', color: '#06b6d4', softBg: '#e0f7fa', darkBg: 'rgba(6,182,212,0.22)' },
  AI_ASSET: { label: 'AI/MCP', glyph: 'AI', color: '#a855f7', softBg: '#f3e8ff', darkBg: 'rgba(168,85,247,0.24)' },
  SERVICE: { label: '微服务', glyph: 'SV', color: '#3b82f6', softBg: '#e8eeff', darkBg: 'rgba(59,130,246,0.24)' },
  CONFIG: { label: '配置', glyph: 'CF', color: '#f59e0b', softBg: '#fef3c7', darkBg: 'rgba(245,158,11,0.24)' },
  FLAG: { label: '开关', glyph: 'FG', color: '#14b8a6', softBg: '#ccfbf1', darkBg: 'rgba(20,184,166,0.24)' },
  POLICY: { label: '策略', glyph: 'PL', color: '#f43f5e', softBg: '#ffe4e6', darkBg: 'rgba(244,63,94,0.24)' },
}
const arrowMarkers = [
  { id: 'mk-blue', color: '#3b82f6' },
  { id: 'mk-cyan', color: '#06b6d4' },
  { id: 'mk-violet', color: '#8b5cf6' },
  { id: 'mk-amber', color: '#f59e0b' },
  { id: 'mk-red', color: '#f43f5e' },
]
function planeMeta(plane: string) {
  return planeMetaMap[plane] || planeMetaMap.SERVICE
}

function isWebShellService(label: string) {
  return /(-web-pc|-web|-h5|-site|-console)$/i.test(label)
}

function classifyServiceDomain(label: string): string {
  const s = label.toLowerCase()
  if (isWebShellService(s)) return 'dom-web'
  if (s.includes('gateway') || s.includes('auth') || s.includes('system') || s.includes('registry')) return 'dom-core'
  if (s.includes('finance') || s.includes('payment')) return 'dom-finance'
  if (s.includes('mall') || s.includes('wms') || s.includes('order')) return 'dom-commerce'
  if (s.includes('iot') || s.includes('irrig')) return 'dom-iot'
  if (s.includes('ai') || s.includes('flow') || s.includes('comm')) return 'dom-ai-comm'
  return 'dom-other'
}

const DOMAIN_DEFS: Record<string, { title: string; glyph: string; accent: string; softBg: string; darkBg: string }> = {
  'grp-frontend': { title: '前端微应用门户矩阵', glyph: 'UI', accent: '#06b6d4', softBg: '#e0f7fa', darkBg: 'rgba(6,182,212,0.22)' },
  'grp-ai': { title: 'AI / MCP / Agent 矩阵', glyph: 'AI', accent: '#a855f7', softBg: '#f3e8ff', darkBg: 'rgba(168,85,247,0.24)' },
  'dom-core': { title: '核心网关与底座域', glyph: 'GW', accent: '#3b82f6', softBg: '#e8eeff', darkBg: 'rgba(59,130,246,0.24)' },
  'dom-finance': { title: '财务与支付域', glyph: 'FN', accent: '#10b981', softBg: '#dcfce7', darkBg: 'rgba(16,185,129,0.22)' },
  'dom-commerce': { title: '电商与仓储域', glyph: 'EC', accent: '#0ea5e9', softBg: '#e0f2fe', darkBg: 'rgba(14,165,233,0.22)' },
  'dom-iot': { title: '物联网与水利域', glyph: 'IO', accent: '#14b8a6', softBg: '#ccfbf1', darkBg: 'rgba(20,184,166,0.22)' },
  'dom-ai-comm': { title: 'AI · 流程 · 通信域', glyph: 'AC', accent: '#8b5cf6', softBg: '#ede9fe', darkBg: 'rgba(139,92,246,0.22)' },
  'dom-web': { title: '前端托管容器域', glyph: 'FE', accent: '#64748b', softBg: '#f1f5f9', darkBg: 'rgba(100,116,139,0.28)' },
  'dom-other': { title: '其他业务服务域', glyph: 'BZ', accent: '#6366f1', softBg: '#e0e7ff', darkBg: 'rgba(99,102,241,0.22)' },
  'grp-config': { title: '抗量子配置中心', glyph: 'CF', accent: '#f59e0b', softBg: '#fef3c7', darkBg: 'rgba(245,158,11,0.22)' },
  'grp-gov': { title: '特性开关 & 流量策略', glyph: 'PL', accent: '#f43f5e', softBg: '#ffe4e6', darkBg: 'rgba(244,63,94,0.22)' },
}

function domainTitle(id: string) {
  return DOMAIN_DEFS[id]?.title || id
}

function nodeToClusterId(n: TopologyNode): string {
  if (n.plane === 'FRONTEND') return 'grp-frontend'
  if (n.plane === 'AI_ASSET') return 'grp-ai'
  if (n.plane === 'CONFIG') return 'grp-config'
  if (n.plane === 'FLAG' || n.plane === 'POLICY') return 'grp-gov'
  return classifyServiceDomain(n.label)
}

const clusterMap = computed(() => {
  const m = new Map<string, TopologyNode[]>()
  for (const n of graph.value?.nodes || []) {
    const cid = nodeToClusterId(n)
    if (!m.has(cid)) m.set(cid, [])
    m.get(cid)!.push(n)
  }
  return m
})

const selectedNode = computed(() => {
  if (!selectedNodeId.value) return null
  return (graph.value?.nodes || []).find((n) => n.id === selectedNodeId.value) || null
})

// -------------------- 视图 1：架构星团总览 --------------------
const clusterScene = computed(() => {
  const colDefs = [
    { key: 'c-left', title: '接入与智能消费层', accent: '#06b6d4', ids: ['grp-frontend', 'grp-ai'] },
    { key: 'c-mid', title: '微服务业务域星团', accent: '#3b82f6', ids: ['dom-core', 'dom-finance', 'dom-commerce', 'dom-iot', 'dom-ai-comm', 'dom-web', 'dom-other'] },
    { key: 'c-right', title: '配置与治理底座层', accent: '#f59e0b', ids: ['grp-config', 'grp-gov'] },
  ]
  const cardW = 264
  const cardH = 92
  const gapY = 20
  const laneW = 304
  const laneGap = 96
  const cards: any[] = []
  const lanes: any[] = []
  const posById = new Map<string, any>()
  let maxH = 440

  colDefs.forEach((col, cIdx) => {
    const activeIds = col.ids.filter((id) => (clusterMap.value.get(id) || []).length > 0)
    const lx = 26 + cIdx * (laneW + laneGap)
    const colH = 68 + activeIds.length * (cardH + gapY) + 12
    if (colH > maxH) maxH = colH
    const totalMembers = activeIds.reduce((s, id) => s + (clusterMap.value.get(id)?.length || 0), 0)
    lanes.push({ key: col.key, title: col.title, accent: col.accent, x: lx, width: laneW, sub: `${activeIds.length} 星团 · ${totalMembers} 资产` })

    // 纵向居中对齐
    const startY = Math.max(70, Math.round((Math.max(480, maxH) - activeIds.length * (cardH + gapY) + gapY) / 2))
    activeIds.forEach((id, rIdx) => {
      const members = clusterMap.value.get(id) || []
      const healthy = members.filter((n) => n.health === 'HEALTHY' || n.health === 'ACTIVE').length
      const pct = members.length ? Math.round((healthy * 100) / members.length) : 100
      const meta = DOMAIN_DEFS[id]
      let sub = `${healthy}/${members.length} 健康在线`
      if (id === 'grp-config') {
        const pqc = members.filter((n) => n.meta?.encrypted).length
        const watchers = members.reduce((a, n) => a + Number(n.meta?.watchers || 0), 0)
        sub = `${members.length} 份 · ${pqc} 加密 · ${watchers} 监听`
      } else if (id === 'grp-ai') {
        const tools = members.reduce((a, n) => a + Number(n.meta?.toolCount || 0), 0)
        sub = `${healthy}/${members.length} 在线 · ${tools} Tools`
      } else if (id.startsWith('dom-')) {
        const insts = members.reduce((a, n) => a + Number(n.meta?.total || 0), 0)
        sub = `${members.length} 服务 · ${insts} 在线实例`
      }
      const card = {
        id,
        domainId: id,
        x: lx + 20,
        y: startY + rIdx * (cardH + gapY),
        w: cardW,
        h: cardH,
        title: meta.title,
        subtitle: sub,
        glyph: meta.glyph,
        accent: meta.accent,
        softBg: meta.softBg,
        darkBg: meta.darkBg,
        healthPct: pct,
        memberCount: members.length,
      }
      cards.push(card)
      posById.set(id, card)
    })
  })

  // 二次纵向居中让 3 列视觉更均衡
  const stageH = Math.max(500, maxH + 24)
  colDefs.forEach((col, cIdx) => {
    const activeIds = col.ids.filter((id) => posById.has(id))
    const totalH = activeIds.length * cardH + Math.max(0, activeIds.length - 1) * gapY
    const startY = Math.round((stageH - 48 - totalH) / 2) + 52
    activeIds.forEach((id, rIdx) => {
      posById.get(id).y = startY + rIdx * (cardH + gapY)
    })
  })

  // 聚合主干光束
  const nodeById = new Map((graph.value?.nodes || []).map((n) => [n.id, n]))
  const agg = new Map<string, { src: string; dst: string; count: number; hasTrace: boolean; hasGov: boolean; isConfig: boolean; latSum: number; latCnt: number }>()
  for (const e of graph.value?.edges || []) {
    const sn = nodeById.get(e.source)
    const dn = nodeById.get(e.target)
    if (!sn || !dn) continue
    const sc = nodeToClusterId(sn)
    const dc = nodeToClusterId(dn)
    if (sc === dc) continue
    const key = `${sc}->${dc}`
    if (!agg.has(key)) agg.set(key, { src: sc, dst: dc, count: 0, hasTrace: false, hasGov: false, isConfig: true, latSum: 0, latCnt: 0 })
    const b = agg.get(key)!
    b.count++
    if (e.relation === 'TRACE_CALLS') {
      b.hasTrace = true
      b.isConfig = false
      if (e.meta?.p95LatencyMs) { b.latSum += Number(e.meta.p95LatencyMs); b.latCnt++ }
    } else if (e.relation === 'GOVERNS') {
      b.hasGov = true
      b.isConfig = false
    } else if (e.relation !== 'WATCHES') {
      b.isConfig = false
    }
  }

  const edges: any[] = []
  let eIdx = 0
  for (const b of agg.values()) {
    const s = posById.get(b.src)
    const t = posById.get(b.dst)
    if (!s || !t) continue
    const leftToRight = s.x <= t.x
    const x1 = leftToRight ? s.x + s.w : s.x
    const y1 = s.y + s.h / 2
    const x2 = leftToRight ? t.x : t.x + t.w
    const y2 = t.y + t.h / 2
    const cx = (x1 + x2) / 2
    const d = `M ${x1} ${y1} C ${cx} ${y1}, ${cx} ${y2}, ${x2} ${y2}`
    const color = b.hasTrace ? '#06b6d4' : b.hasGov ? '#a855f7' : b.isConfig ? '#f59e0b' : '#3b82f6'
    const markerId = b.hasTrace ? 'mk-cyan' : b.hasGov ? 'mk-violet' : b.isConfig ? 'mk-amber' : 'mk-blue'
    const label = b.hasTrace && b.latCnt ? `${b.count} 链路 · ${Math.round(b.latSum / b.latCnt)}ms` : `${b.count} 条关联`
    edges.push({
      id: `ce-${b.src}-${b.dst}`,
      pathId: `cp-${eIdx++}`,
      source: b.src,
      target: b.dst,
      sourceLabel: domainTitle(b.src),
      targetLabel: domainTitle(b.dst),
      d,
      mx: cx,
      my: (y1 + y2) / 2,
      color,
      markerId,
      strokeWidth: Math.min(4.5, 1.8 + Math.log2(b.count + 1) * 0.75),
      dashArray: b.isConfig ? '6 5' : undefined,
      glow: b.hasTrace || !b.isConfig,
      animated: true,
      doubleOrb: b.count >= 4 || b.hasTrace,
      dur: b.hasTrace ? 1.8 : b.isConfig ? 3.4 : 2.5,
      opacity: hoverNodeId.value ? (hoverNodeId.value === b.src || hoverNodeId.value === b.dst ? 1 : 0.16) : 0.9,
      showLabel: !hoverNodeId.value || hoverNodeId.value === b.src || hoverNodeId.value === b.dst,
      label,
      labelW: Math.max(76, label.length * 8.5 + 18),
      badge: label,
      impacted: false,
    })
  }

  return { nodes: cards, lanes, edges, width: 26 + 3 * laneW + 2 * laneGap + 26, height: stageH }
})

const selectedCluster = computed(() => {
  if (!selectedClusterId.value) return null
  return clusterScene.value.nodes.find((c: any) => c.id === selectedClusterId.value) || null
})

const filteredClusterMembers = computed(() => {
  const raw = clusterMap.value.get(selectedClusterId.value) || []
  const kw = memberFilter.value.trim().toLowerCase()
  if (!kw) return raw
  return raw.filter((m) => m.label.toLowerCase().includes(kw) || m.id.toLowerCase().includes(kw))
})

function clusterNodeOpacity(id: string) {
  if (!hoverNodeId.value) return 1
  if (hoverNodeId.value === id) return 1
  return clusterScene.value.edges.some((e: any) => (e.source === hoverNodeId.value && e.target === id) || (e.target === hoverNodeId.value && e.source === id)) ? 1 : 0.28
}

// -------------------- 视图 2：单节点聚焦雷达（Ego Focus） --------------------
const egoCenter = ref<{ x: number; y: number } | null>({ x: 510, y: 270 })
const egoScene = computed(() => {
  const target = selectedNode.value
  if (!target) return { nodes: [], lanes: [], edges: [], width: 1020, height: 540 }
  const nodeById = new Map((graph.value?.nodes || []).map((n) => [n.id, n]))
  const callers = new Set<string>()
  const callees = new Set<string>()
  for (const e of graph.value?.edges || []) {
    if (e.target === target.id && nodeById.has(e.source)) callers.add(e.source)
    if (e.source === target.id && nodeById.has(e.target)) callees.add(e.target)
  }
  const nw = 208
  const nh = 58
  const leftList = Array.from(callers).slice(0, 12).map((id) => nodeById.get(id)!)
  const rightList = Array.from(callees).slice(0, 12).map((id) => nodeById.get(id)!)
  const maxSide = Math.max(leftList.length, rightList.length, 3)
  const height = Math.max(520, maxSide * 74 + 90)
  const centerY = Math.round(height / 2)
  egoCenter.value = { x: 520, y: centerY }

  const nodes: any[] = []
  const posMap = new Map<string, any>()
  const centerNode = { ...target, x: 520 - nw / 2, y: centerY - nh / 2, w: nw, h: nh }
  nodes.push(centerNode)
  posMap.set(target.id, centerNode)

  const leftStart = centerY - (leftList.length * 72 - 14) / 2
  leftList.forEach((n, i) => {
    const p = { ...n, x: 70, y: leftStart + i * 72, w: nw, h: nh }
    nodes.push(p)
    posMap.set(n.id, p)
  })
  const rightStart = centerY - (rightList.length * 72 - 14) / 2
  rightList.forEach((n, i) => {
    const p = { ...n, x: 1040 - 70 - nw, y: rightStart + i * 72, w: nw, h: nh }
    nodes.push(p)
    posMap.set(n.id, p)
  })

  const edges = buildEntityEdges(
    (graph.value?.edges || []).filter((e) => (e.target === target.id && posMap.has(e.source)) || (e.source === target.id && posMap.has(e.target))),
    posMap
  )
  return { nodes, lanes: [], edges, width: 1040, height }
})

// -------------------- 视图 3 & 4：域钻取明细 / 全量明细（支持拖拽） --------------------
const entityScene = computed(() => {
  const all = graph.value?.nodes || []
  let subset: TopologyNode[] = []
  if (viewMode.value === 'domain' && activeDomainId.value) {
    const coreMembers = clusterMap.value.get(activeDomainId.value) || []
    const coreIds = new Set(coreMembers.map((n) => n.id))
    const related = new Set<string>()
    for (const e of graph.value?.edges || []) {
      if (coreIds.has(e.source) && !coreIds.has(e.target)) related.add(e.target)
      if (coreIds.has(e.target) && !coreIds.has(e.source)) related.add(e.source)
    }
    subset = all.filter((n) => coreIds.has(n.id) || related.has(n.id))
  } else {
    subset = all.filter((n) => !(hideWebShells.value && n.plane === 'SERVICE' && isWebShellService(n.label)))
  }

  const nw = 204
  const nh = 56
  const colDefs = [
    { key: 'l-in', title: '前端 / AI 消费层', accent: '#06b6d4', match: (n: TopologyNode) => n.plane === 'FRONTEND' || n.plane === 'AI_ASSET' },
    { key: 'l-svc', title: '后端微服务层', accent: '#3b82f6', match: (n: TopologyNode) => n.plane === 'SERVICE' },
    { key: 'l-gov', title: '配置 · 开关 · 策略', accent: '#f59e0b', match: (n: TopologyNode) => ['CONFIG', 'FLAG', 'POLICY'].includes(n.plane) },
  ]
  const nodes: any[] = []
  const lanes: any[] = []
  const posMap = new Map<string, any>()
  let curX = 24
  let maxH = 440

  for (const col of colDefs) {
    const items = subset.filter(col.match)
    const subCols = items.length > 8 ? 2 : 1
    const laneW = 32 + subCols * nw + (subCols - 1) * 18
    const rows = Math.ceil(Math.max(1, items.length) / subCols)
    const colH = 74 + rows * 72 + 24
    if (colH > maxH) maxH = colH
    lanes.push({ key: col.key, title: col.title, accent: col.accent, x: curX, width: laneW, sub: `${items.length} 项` })
    items.forEach((n, idx) => {
      const off = draggedOffsets[n.id] || { dx: 0, dy: 0 }
      const p = {
        ...n,
        x: curX + 16 + (idx % subCols) * (nw + 18) + off.dx,
        y: 66 + Math.floor(idx / subCols) * 72 + off.dy,
        w: nw,
        h: nh,
      }
      nodes.push(p)
      posMap.set(n.id, p)
    })
    curX += laneW + 64
  }

  const rawEdges = (graph.value?.edges || []).filter((e) => {
    if (!posMap.has(e.source) || !posMap.has(e.target)) return false
    if (viewMode.value === 'mesh' && e.relation === 'WATCHES' && !hoverNodeId.value && !selectedNodeId.value) return false
    if (viewMode.value === 'mesh' && e.relation === 'WATCHES') {
      const active = hoverNodeId.value || selectedNodeId.value
      return e.source === active || e.target === active
    }
    return true
  })
  return { nodes, lanes, edges: buildEntityEdges(rawEdges, posMap), width: Math.max(960, curX - 64 + 24), height: maxH + 20 }
})

const directSet = computed(() => new Set((blast.value?.directlyImpacted || []).map((n) => n.id)))
const transitiveSet = computed(() => new Set((blast.value?.transitivelyImpacted || []).map((n) => n.id)))
const impactedSet = computed(() => {
  const s = new Set<string>()
  if (!blast.value) return s
  s.add(blast.value.targetNodeId)
  blast.value.directlyImpacted.forEach((n) => s.add(n.id))
  blast.value.transitivelyImpacted.forEach((n) => s.add(n.id))
  return s
})

function buildEntityEdges(rawEdges: any[], posMap: Map<string, any>) {
  return rawEdges.map((e, i) => {
    const s = posMap.get(e.source)
    const t = posMap.get(e.target)
    if (!s || !t) return null
    const leftToRight = s.x <= t.x
    const x1 = leftToRight ? s.x + s.w : s.x
    const y1 = s.y + s.h / 2
    const x2 = leftToRight ? t.x : t.x + t.w
    const y2 = t.y + t.h / 2
    const cx = (x1 + x2) / 2
    const d = Math.abs(s.x - t.x) < 12
      ? `M ${s.x + s.w} ${y1} C ${s.x + s.w + 48} ${y1}, ${t.x + t.w + 48} ${y2}, ${t.x + t.w} ${y2}`
      : `M ${x1} ${y1} C ${cx} ${y1}, ${cx} ${y2}, ${x2} ${y2}`
    const impacted = impactedSet.value.has(e.source) && impactedSet.value.has(e.target)
    const isTrace = e.relation === 'TRACE_CALLS'
    const isWatch = e.relation === 'WATCHES'
    const errRate = Number(e.meta?.errorRatePct || 0)

    let color = '#3b82f6'
    let markerId = 'mk-blue'
    if (impacted) { color = '#f43f5e'; markerId = 'mk-red' }
    else if (isTrace) { color = errRate >= 5 ? '#f43f5e' : errRate > 0 ? '#f59e0b' : '#06b6d4'; markerId = errRate >= 5 ? 'mk-red' : errRate > 0 ? 'mk-amber' : 'mk-cyan' }
    else if (e.relation === 'GOVERNS') { color = '#8b5cf6'; markerId = 'mk-violet' }
    else if (isWatch) { color = '#f59e0b'; markerId = 'mk-amber' }

    const label = isTrace
      ? `${e.meta?.protocol || 'TRACE'}${e.meta?.p95LatencyMs ? ` · ${e.meta.p95LatencyMs}ms` : ''}`
      : e.relation === 'GOVERNS' ? 'GOVERNS' : ''

    const hi = hoverNodeId.value ? (e.source === hoverNodeId.value || e.target === hoverNodeId.value) : true
    return {
      id: `ee-${e.source}-${e.target}-${e.relation}-${i}`,
      pathId: `ep-${i}`,
      source: e.source,
      target: e.target,
      sourceLabel: s.label,
      targetLabel: t.label,
      rawSourceSvc: s.plane === 'SERVICE' ? s.label : '',
      rawTargetSvc: t.plane === 'SERVICE' ? t.label : '',
      d,
      mx: cx,
      my: (y1 + y2) / 2,
      color,
      markerId,
      strokeWidth: impacted ? 2.6 : isTrace ? 2.2 : 1.5,
      dashArray: isWatch ? '5 4' : undefined,
      glow: impacted || isTrace || selectedEdge.value?.id === `ee-${e.source}-${e.target}-${e.relation}-${i}`,
      animated: !isWatch || impacted,
      doubleOrb: impacted || isTrace,
      dur: impacted ? 1.5 : isTrace ? 1.8 : 2.8,
      opacity: hi ? 0.92 : 0.14,
      showLabel: isTrace || impacted,
      label,
      labelW: Math.max(70, label.length * 7.8 + 16),
      badge: label || e.relation,
      impacted,
    }
  }).filter(Boolean) as any[]
}

const activeScene = computed(() => {
  if (viewMode.value === 'cluster') return clusterScene.value
  if (viewMode.value === 'ego') return egoScene.value
  return entityScene.value
})
const renderNodes = computed<any[]>(() => activeScene.value.nodes)
const renderLanes = computed<any[]>(() => activeScene.value.lanes)
const renderEdges = computed<any[]>(() => activeScene.value.edges)
const stageWidth = computed(() => activeScene.value.width)
const stageHeight = computed(() => activeScene.value.height)

const hoveredEntity = computed(() => {
  if (viewMode.value === 'cluster' || !hoverNodeId.value) return null
  return renderNodes.value.find((n: any) => n.id === hoverNodeId.value) || null
})

function entityNodeOpacity(id: string) {
  if (!hoverNodeId.value) return 1
  if (hoverNodeId.value === id) return 1
  return renderEdges.value.some((e: any) => (e.source === hoverNodeId.value && e.target === id) || (e.target === hoverNodeId.value && e.source === id)) ? 1 : 0.22
}
function entityCardFill(n: any) {
  if (isDark.value) {
    if (n.id === selectedNodeId.value) return '#16274a'
    if (directSet.value.has(n.id)) return '#3d1524'
    if (transitiveSet.value.has(n.id)) return '#35250e'
    return '#10182b'
  }
  if (n.id === selectedNodeId.value) return '#eef4ff'
  if (directSet.value.has(n.id)) return '#fff1f2'
  if (transitiveSet.value.has(n.id)) return '#fffbeb'
  return '#ffffff'
}
function entityCardStroke(n: any) {
  if (n.id === selectedNodeId.value) return '#38bdf8'
  if (directSet.value.has(n.id)) return '#f43f5e'
  if (transitiveSet.value.has(n.id)) return '#f59e0b'
  if (hoverNodeId.value === n.id) return planeMeta(n.plane).color
  return isDark.value ? 'rgba(148,163,184,0.28)' : '#d5dfec'
}
function entityCardStrokeWidth(n: any) {
  return n.id === selectedNodeId.value || directSet.value.has(n.id) ? 2.2 : hoverNodeId.value === n.id ? 1.8 : 1.1
}
function entityFilter(n: any) {
  if (n.id === selectedNodeId.value) return 'url(#heroGlow)'
  if (directSet.value.has(n.id)) return 'url(#dangerGlow)'
  return isDark.value ? 'url(#cardShadowDark)' : 'url(#cardShadowLight)'
}
function impactTag(id: string) {
  if (id === selectedNodeId.value && blast.value) return { text: '目标', bg: '#2563eb' }
  if (directSet.value.has(id)) return { text: '直接', bg: '#e11d48' }
  if (transitiveSet.value.has(id)) return { text: '级联', bg: '#d97706' }
  return null
}

function formatNodeMeta(n: TopologyNode) {
  const m = n.meta || {}
  if (n.plane === 'SERVICE' && m.total !== undefined) return `${m.healthy ?? 0}/${m.total} 实例`
  if (n.plane === 'AI_ASSET' && m.toolCount) return `${m.toolCount} Tools`
  if (n.plane === 'CONFIG' && m.revision !== undefined) return `v${m.revision}${m.encrypted ? '·PQC' : ''} · ${m.watchers ?? 0}监听`
  if (n.plane === 'FRONTEND' && m.version) return `${m.version}${m.latencyMs ? ` · ${m.latencyMs}ms` : ''}`
  if (n.plane === 'FLAG' && m.rolloutPercent !== undefined) return `放量 ${m.rolloutPercent}%`
  if (n.plane === 'POLICY' && m.priority !== undefined) return `P${m.priority}`
  return n.subType
}
function trimLabel(s: string, max = 16) {
  return s.length > max ? `${s.slice(0, max - 1)}…` : s
}

const ringCircumference = 2 * Math.PI * 36
function riskOffset(score: number) { return ringCircumference * (1 - Math.max(0, Math.min(100, score)) / 100) }
function riskRingColor(level: string) { return level === 'CRITICAL' || level === 'HIGH' ? '#f43f5e' : level === 'MEDIUM' ? '#f59e0b' : '#10b981' }
function riskTone(level: string) { return level === 'CRITICAL' || level === 'HIGH' ? 'err' : level === 'MEDIUM' ? 'amber' : 'ok' }

// -------------------- 交互动作 --------------------
function enterClusterMode() {
  viewMode.value = 'cluster'
  activeDomainId.value = ''
  selectedNodeId.value = ''
  selectedEdge.value = null
  nextTickFit()
}
function enterDomain(domainId: string) {
  activeDomainId.value = domainId
  selectedClusterId.value = domainId
  selectedNodeId.value = ''
  viewMode.value = 'domain'
  deckTab.value = 'govern'
  nextTickFit()
}
function onClusterCardClick(card: any) {
  if (selectedClusterId.value === card.id) {
    enterDomain(card.id)
  } else {
    selectedClusterId.value = card.id
    selectedNodeId.value = ''
    deckTab.value = 'govern'
  }
}
function onEntityNodeClick(node: TopologyNode) {
  selectedNodeId.value = node.id
  searchNodeId.value = node.id
  selectedEdge.value = null
  deckTab.value = 'govern'
  loadNodeDetail(node)
}
function focusEntityEgo(node: TopologyNode) {
  selectedNodeId.value = node.id
  searchNodeId.value = node.id
  activeDomainId.value = nodeToClusterId(node)
  viewMode.value = 'ego'
  deckTab.value = 'govern'
  loadNodeDetail(node)
  nextTickFit()
}
function onSearchPick(id: string) {
  if (!id) { enterClusterMode(); return }
  const n = (graph.value?.nodes || []).find((x) => x.id === id)
  if (n) focusEntityEgo(n)
}
function onEdgeClick(edge: any) {
  selectedEdge.value = edge
}

async function loadNodeDetail(node: TopologyNode) {
  nodeInstances.value = []
  configWatchers.value = null
  flagEvalRes.value = null
  loadingDetail.value = true
  try {
    if (node.plane === 'SERVICE') {
      const snap = await registryApi.listInstances(activeNs.value, 'DEFAULT_GROUP', node.label)
      nodeInstances.value = snap.instances || []
    } else if (node.plane === 'CONFIG') {
      configWatchers.value = await registryApi.listConfigWatchers(activeNs.value, 'DEFAULT_GROUP', node.label)
    }
  } catch {
  } finally {
    loadingDetail.value = false
  }
}

async function doToggleInstance(inst: InstanceItem) {
  await registryApi.governInstance({
    namespaceId: inst.namespaceId, groupName: inst.groupName, serviceName: inst.serviceName,
    instanceId: inst.instanceId, enabled: !inst.enabled,
  })
  ElMessage.success(inst.enabled ? `已摘流 ${inst.ip}:${inst.port}` : `已恢复 ${inst.ip}:${inst.port}`)
  if (selectedNode.value) await loadNodeDetail(selectedNode.value)
  loadGraph(false)
}
async function doSetWeight(inst: InstanceItem, weight: number) {
  await registryApi.governInstance({
    namespaceId: inst.namespaceId, groupName: inst.groupName, serviceName: inst.serviceName,
    instanceId: inst.instanceId, weight,
  })
  ElMessage.success(`已调整权重 -> ${weight}`)
  inst.weight = weight
}
async function doProbeFrontend() {
  if (!selectedNode.value) return
  const code = String(selectedNode.value.meta?.appCode || selectedNode.value.id.replace('fe:', ''))
  probing.value = true
  try {
    const res = await registryApi.probeFrontendApp(activeNs.value, code)
    ElMessage.success(`探活完成：${res.healthStatus} (${res.lastLatencyMs}ms)`)
    loadGraph(false)
  } finally { probing.value = false }
}
async function doToggleFrontend(enabled: boolean) {
  if (!selectedNode.value) return
  const code = String(selectedNode.value.meta?.appCode || selectedNode.value.id.replace('fe:', ''))
  await registryApi.toggleFrontendApp(activeNs.value, code, enabled)
  ElMessage.success(enabled ? '已启用前端应用' : '已停用前端应用')
  loadGraph(false)
}
async function doProbeAi() {
  if (!selectedNode.value) return
  const code = String(selectedNode.value.meta?.assetCode || selectedNode.value.id.replace('ai:', ''))
  probing.value = true
  try {
    const res = await registryApi.probeAiAsset(activeNs.value, code)
    ElMessage.success(`协议探活完成：${res.healthStatus} (${res.lastLatencyMs}ms)`)
    loadGraph(false)
  } finally { probing.value = false }
}
async function openConfigPreview() {
  if (!selectedNode.value) return
  const item = await registryApi.getConfigDetail(activeNs.value, 'DEFAULT_GROUP', selectedNode.value.label, true)
  cfgPreviewText.value = item.content || ''
  cfgPreviewDlg.value = true
}
async function doEvalFlag() {
  if (!selectedNode.value) return
  const key = String(selectedNode.value.meta?.flagKey || selectedNode.value.id.replace('flag:', ''))
  flagEvalRes.value = await registryApi.evaluateFlag({ namespaceId: activeNs.value, flagKey: key, targetingKey: flagTargetKey.value || 'anon' })
}

function openQuickPolicy(svc: string) {
  policyForm.serviceName = svc
  policyForm.policyCode = `route-${svc}-${Date.now().toString().slice(-4)}`
  policyDlg.value = true
}
async function submitQuickPolicy() {
  try {
    await registryApi.saveTrafficPolicy({
      namespaceId: activeNs.value, policyCode: policyForm.policyCode, policyName: `快捷路由 ${policyForm.serviceName}`,
      serviceName: policyForm.serviceName, policyType: 'ROUTE', priority: 50, specJson: policyForm.specJson, enabled: true,
    })
    ElMessage.success('路由策略已下发并刷新拓扑')
    policyDlg.value = false
    loadGraph(false)
  } catch (e: any) { ElMessage.error(e?.message || '下发失败') }
}

async function runBlastAndTab() {
  if (!selectedNodeId.value) return
  simulating.value = true
  try {
    blast.value = await registryApi.simulateBlastRadius(activeNs.value, selectedNodeId.value)
    deckTab.value = 'blast'
  } catch (e: any) {
    ElMessage.error(e?.message || '爆炸半径推演失败')
  } finally {
    simulating.value = false
  }
}

// 缩放与拖拽（支持画布平移 + 明细图单节点自由拖拽）
function adjustZoom(delta: number) { zoom.value = Math.max(0.4, Math.min(1.8, Number((zoom.value + delta).toFixed(2)))) }
function nextTickFit() { nextTick(() => fitView()) }
function fitView() {
  const vp = viewportRef.value
  if (!vp) return
  const vw = vp.clientWidth || 860
  const vh = vp.clientHeight || 560
  const z = Math.max(0.42, Math.min(1.12, Math.min((vw - 24) / Math.max(1, stageWidth.value), (vh - 28) / Math.max(1, stageHeight.value))))
  zoom.value = Number(z.toFixed(2))
  panX.value = Math.max(8, Math.round((vw - stageWidth.value * zoom.value) / 2))
  panY.value = Math.max(8, Math.round((vh - stageHeight.value * zoom.value) / 2))
}
function onWheel(e: WheelEvent) { adjustZoom(e.deltaY < 0 ? 0.08 : -0.08) }
function onCanvasMouseDown(e: MouseEvent) {
  dragMode = 'canvas'
  isDraggingCanvas.value = true
  dragStartX = e.clientX
  dragStartY = e.clientY
  originX = panX.value
  originY = panY.value
}
function onNodeMouseDown(node: any, e: MouseEvent) {
  if (viewMode.value !== 'mesh' && viewMode.value !== 'domain') return
  dragMode = 'node'
  dragNodeId = node.id
  dragStartX = e.clientX
  dragStartY = e.clientY
  const cur = draggedOffsets[node.id] || { dx: 0, dy: 0 }
  originX = cur.dx
  originY = cur.dy
}
function onCanvasMouseMove(e: MouseEvent) {
  if (dragMode === 'canvas') {
    panX.value = originX + (e.clientX - dragStartX)
    panY.value = originY + (e.clientY - dragStartY)
  } else if (dragMode === 'node' && dragNodeId) {
    draggedOffsets[dragNodeId] = {
      dx: originX + (e.clientX - dragStartX) / zoom.value,
      dy: originY + (e.clientY - dragStartY) / zoom.value,
    }
  }
}
function onCanvasMouseUp() { dragMode = 'none'; isDraggingCanvas.value = false; dragNodeId = '' }
function onCanvasLeave() { onCanvasMouseUp(); hoverNodeId.value = '' }
function onNodeEnter(node: TopologyNode, e: MouseEvent) { hoverNodeId.value = node.id; positionTooltip(e) }
function onNodeMove(e: MouseEvent) { positionTooltip(e) }
function positionTooltip(e: MouseEvent) {
  const vp = viewportRef.value
  if (!vp) return
  const rect = vp.getBoundingClientRect()
  tooltipX.value = Math.min(e.clientX - rect.left + 16, Math.max(12, rect.width - 250))
  tooltipY.value = Math.min(e.clientY - rect.top + 16, Math.max(12, rect.height - 100))
}
function toggleFullscreen() { isFullscreen.value = !isFullscreen.value; nextTickFit() }
function onNsSwitch(v: string) { emit('update:globalNs', v) }

async function loadGraph(shouldFit = true) {
  loadingGraph.value = true
  try {
    graph.value = await registryApi.getTopologyGraph(activeNs.value)
    const now = new Date()
    lastSyncLabel.value = `${String(now.getHours()).padStart(2, '0')}:${String(now.getMinutes()).padStart(2, '0')}:${String(now.getSeconds()).padStart(2, '0')}`
    if (shouldFit) await nextTickFit()
  } catch (e: any) {
    if (shouldFit) ElMessage.error(e?.message || '加载拓扑图失败')
  } finally {
    loadingGraph.value = false
  }
}

function toggleLiveSync() {
  liveSync.value = !liveSync.value
  startOrStopSync()
}
function startOrStopSync() {
  if (syncTimer) { window.clearInterval(syncTimer); syncTimer = undefined }
  if (liveSync.value) {
    syncTimer = window.setInterval(() => {
      loadGraph(false)
    }, 10_000)
  }
}

watch(() => props.globalNs, () => {
  enterClusterMode()
  loadGraph(true)
})
onMounted(() => {
  loadGraph(true)
  startOrStopSync()
})
onBeforeUnmount(() => { if (syncTimer) window.clearInterval(syncTimer) })
</script>

<style scoped lang="scss">
.topo-stack { display: flex; flex-direction: column; gap: 16px; }
.topo-shell.is-fullscreen {
  position: fixed; inset: 12px; z-index: 1500; display: flex; flex-direction: column;
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.34);
  .topo-split { flex: 1; min-height: 0; }
  .topo-viewport, .blast-panel { height: 100%; max-height: none; }
}
.topo-toolbar { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 10px; }
.live-badge {
  display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 10px;
  border-radius: 999px; background: #e4f7ed; color: #006e37; font-size: 11.5px; font-weight: 700; cursor: pointer;
  .live-dot { width: 7px; height: 7px; border-radius: 999px; background: #10b981; animation: livePulse 1.8s infinite; }
  &.off { background: #f1f5f9; color: #64748b; .live-dot { background: #94a3b8; animation: none; } }
}
@keyframes livePulse { 0%, 100% { transform: scale(1); opacity: 1; } 50% { transform: scale(1.45); opacity: 0.45; } }

.studio-strip {
  display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 10px;
  padding: 7px 10px; margin-bottom: 12px; border-radius: 12px; background: var(--reg-sunken); border: 1px solid var(--reg-line);
}
.seg-group { display: inline-flex; padding: 2px; border-radius: 9px; background: rgba(148, 163, 184, 0.18); gap: 2px; }
.seg-btn {
  border: 0; background: transparent; padding: 4px 10px; border-radius: 7px; font-size: 12px; font-weight: 600;
  color: var(--reg-ink-body); cursor: pointer; transition: all 140ms ease;
  &:disabled { opacity: 0.4; cursor: not-allowed; }
  &.active { background: #fff; color: var(--reg-brand-deep); box-shadow: 0 1px 4px rgba(15, 23, 42, 0.1); }
}
.breadcrumbs { display: flex; align-items: center; gap: 5px; font-size: 12px; }
.crumb-btn {
  border: 0; background: transparent; padding: 2px 6px; border-radius: 6px; color: var(--reg-ink-mute); cursor: pointer; font-weight: 600;
  &:hover { background: rgba(59, 130, 246, 0.1); color: var(--reg-brand-deep); }
  &.current { color: var(--reg-brand-deep); background: var(--reg-brand-wash); }
}
.crumb-sep { color: #94a3b8; }
.crumb-now { font-weight: 700; color: var(--reg-ink); padding: 2px 6px; background: #fff; border-radius: 6px; border: 1px solid var(--reg-line); }
.studio-right { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.toggle-chip {
  height: 26px; padding: 0 10px; border-radius: 8px; border: 1px solid var(--reg-line); background: #fff;
  color: var(--reg-ink-body); font-size: 11.5px; font-weight: 600; cursor: pointer;
  &.active { border-color: rgba(16, 185, 129, 0.45); background: #ecfdf5; color: #047857; }
}

.topo-split { display: grid; grid-template-columns: minmax(0, 1fr) 338px; gap: 14px; }
.topo-viewport {
  position: relative; height: 600px; overflow: hidden; border-radius: 16px; border: 1px solid var(--reg-line);
  cursor: grab; user-select: none;
  &.dragging { cursor: grabbing; }
  &.theme-dark {
    border-color: #1e293b; background-color: #09101f;
    background-image:
      radial-gradient(circle at 20% 20%, rgba(56, 189, 248, 0.08), transparent 42%),
      radial-gradient(circle at 80% 75%, rgba(168, 85, 247, 0.08), transparent 44%),
      radial-gradient(rgba(148, 163, 184, 0.14) 1px, transparent 1px);
    background-size: 100% 100%, 100% 100%, 24px 24px;
  }
  &.theme-light {
    background-color: #f6f9fe;
    background-image: radial-gradient(rgba(59, 130, 246, 0.16) 1px, transparent 1px);
    background-size: 22px 22px;
  }
}
.topo-svg { display: block; transition: transform 80ms ease-out; }
.dragging .topo-svg { transition: none; }

.edge-ribbon {
  position: absolute; top: 12px; left: 12px; right: 12px; z-index: 12;
  display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: 12px;
  background: rgba(15, 23, 42, 0.9); color: #f8fafc; backdrop-filter: blur(12px);
  border: 1px solid rgba(56, 189, 248, 0.35); box-shadow: 0 12px 30px rgba(2, 6, 23, 0.45);
  .er-dot { width: 9px; height: 9px; border-radius: 999px; flex-shrink: 0; }
  .er-title { font-size: 12.5px; font-weight: 700; }
  .er-pill { font-size: 11px; padding: 2px 8px; border-radius: 999px; background: rgba(56, 189, 248, 0.18); color: #7dd3fc; }
  .er-actions { margin-left: auto; display: flex; align-items: center; gap: 6px; }
  .er-close { border: 0; background: transparent; color: #94a3b8; cursor: pointer; font-size: 13px; padding: 2px 6px; &:hover { color: #fff; } }
}

.lane-title { font-size: 12.5px; font-weight: 700; }
.lane-count { font-size: 10.5px; font-weight: 600; }
.edge-group { cursor: pointer; transition: opacity 150ms ease; }
.edge-pill-txt { font-size: 9.5px; font-weight: 700; }
.topo-node { cursor: pointer; transition: opacity 150ms ease; }
.cluster-glyph { font-size: 12.5px; font-weight: 800; }
.cluster-title { font-size: 13.5px; font-weight: 800; }
.cluster-sub { font-size: 10.5px; }
.cluster-pct { font-size: 10.5px; font-weight: 700; }
.drill-cue { font-size: 10.5px; font-weight: 700; }
.plane-glyph { font-size: 10px; font-weight: 800; }
.node-title { font-size: 12px; font-weight: 700; }
.node-sub { font-size: 10px; }
.impact-tag-txt { font-size: 9.5px; font-weight: 700; fill: #fff; }

.sonar-wave { transform-box: fill-box; transform-origin: center; animation: sonarOut 2.8s ease-out infinite; &.delay { animation-delay: 1.4s; } }
@keyframes sonarOut { 0% { transform: scale(1); opacity: 0.7; } 100% { transform: scale(5); opacity: 0; } }
.health-pulse { transform-box: fill-box; transform-origin: center; animation: hPulse 2s ease-out infinite; }
@keyframes hPulse { 0% { transform: scale(1); opacity: 0.85; } 100% { transform: scale(2.8); opacity: 0; } }

.hud-zoom, .hud-legend {
  position: absolute; bottom: 12px; display: inline-flex; align-items: center; gap: 6px; padding: 5px 10px;
  border-radius: 999px; backdrop-filter: blur(12px); font-size: 11px; border: 1px solid rgba(148, 163, 184, 0.25);
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.22);
}
.theme-dark .hud-zoom, .theme-dark .hud-legend { background: rgba(15, 23, 42, 0.84); color: #cbd5e1; }
.theme-light .hud-zoom, .theme-light .hud-legend { background: rgba(255, 255, 255, 0.88); color: #334155; }
.hud-zoom { left: 12px; button { border: 0; background: transparent; color: inherit; font-weight: 700; cursor: pointer; padding: 0 5px; } .hud-sep { width: 1px; height: 12px; background: rgba(148, 163, 184, 0.4); } }
.hud-legend { right: 12px; gap: 10px; }
.lg-item { display: inline-flex; align-items: center; gap: 5px; font-weight: 600; }
.lg-line {
  width: 14px; border-top: 2px solid;
  &.solid-blue { border-color: #3b82f6; } &.flow-cyan { border-top-style: dashed; border-color: #06b6d4; }
  &.solid-violet { border-color: #8b5cf6; } &.dash-amber { border-top-style: dashed; border-color: #f59e0b; }
  &.flow-red { border-top-style: dashed; border-color: #f43f5e; }
}

.topo-tooltip {
  position: absolute; pointer-events: none; z-index: 10; width: 235px; padding: 10px 12px; border-radius: 12px;
  backdrop-filter: blur(14px); background: rgba(15, 23, 42, 0.94); color: #f8fafc;
  border: 1px solid rgba(56, 189, 248, 0.3); box-shadow: 0 14px 32px rgba(2, 6, 23, 0.42);
}
.tt-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 4px; }
.tt-badge { color: #fff; font-size: 10px; font-weight: 700; padding: 2px 7px; border-radius: 6px; }
.tt-health { font-size: 10px; font-weight: 700; &.healthy, &.active { color: #10b981; } &.degraded { color: #f59e0b; } &.down { color: #f43f5e; } }
.tt-title { font-size: 12.5px; font-weight: 700; word-break: break-all; }
.tt-hint { font-size: 10.5px; color: #7dd3fc; margin-top: 4px; }

/* 右侧指挥台 */
.blast-panel {
  border: 1px solid var(--reg-line); border-radius: 16px; padding: 14px; background: var(--reg-surface);
  display: flex; flex-direction: column; gap: 10px; max-height: 600px; overflow-y: auto;
}
.deck-tabs { display: grid; grid-template-columns: 1fr 1fr; gap: 4px; padding: 3px; background: var(--reg-sunken); border-radius: 10px; }
.deck-tab {
  border: 0; background: transparent; padding: 6px 8px; border-radius: 8px; font-size: 12.5px; font-weight: 700;
  color: var(--reg-ink-mute); cursor: pointer;
  em { font-style: normal; font-size: 11px; margin-left: 3px; }
  &.active { background: #fff; color: var(--reg-brand-deep); box-shadow: 0 1px 4px rgba(15, 23, 42, 0.1); }
}
.deck-hero { padding: 10px 12px; border-radius: 12px; background: linear-gradient(135deg, #f4f7fc, #eef2ff); border: 1px solid var(--reg-line); }
.dh-row { display: flex; justify-content: space-between; align-items: center; }
.dh-title { font-size: 13.5px; font-weight: 800; color: var(--reg-ink); word-break: break-all; }
.dh-sub { font-size: 11px; color: var(--reg-ink-mute); margin-top: 3px; }
.dh-actions { display: flex; gap: 6px; margin-top: 8px; }
.quick-bar { display: flex; flex-wrap: wrap; gap: 6px; }
.member-list, .inst-list { display: flex; flex-direction: column; gap: 6px; }
.member-item {
  border: 1px solid var(--reg-line); background: #fff; border-radius: 9px; padding: 7px 10px;
  display: flex; align-items: center; gap: 8px; cursor: pointer; text-align: left;
  &:hover { border-color: var(--reg-brand); background: var(--reg-brand-wash); }
  .m-dot { width: 7px; height: 7px; border-radius: 999px; background: #10b981; &.degraded { background: #f59e0b; } &.down { background: #f43f5e; } }
  .m-name { font-size: 11.5px; font-weight: 700; flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .m-meta { font-size: 10px; color: var(--reg-ink-mute); }
}
.inst-card {
  border: 1px solid var(--reg-line); border-radius: 10px; padding: 8px 10px; background: var(--reg-sunken);
  .ic-top { display: flex; justify-content: space-between; align-items: center; }
  .ic-addr { font-size: 11.5px; font-weight: 700; }
  .ic-bot { display: flex; align-items: center; gap: 8px; margin-top: 6px; }
}
.kv-box { font-size: 11.5px; line-height: 1.7; padding: 8px 10px; border-radius: 10px; background: var(--reg-sunken); border: 1px solid var(--reg-line); }
.mini-pre { margin: 0; padding: 8px; border-radius: 8px; background: #0f172a; color: #e2e8f0; font-size: 11px; overflow: auto; }
.risk-hero { display: flex; align-items: center; gap: 12px; padding: 10px; border-radius: 12px; background: linear-gradient(135deg, #f4f7fc, #eef2ff); border: 1px solid var(--reg-line); }
.risk-ring { width: 78px; height: 78px; flex-shrink: 0; }
.ring-num { font-size: 20px; font-weight: 800; fill: #0f172a; }
.ring-sub { font-size: 9.5px; fill: #64748b; font-weight: 600; }
.risk-info { flex: 1; min-width: 0; }
.blast-target { font-size: 12px; font-weight: 700; color: var(--reg-brand-deep); word-break: break-all; }
.blast-kpis { display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }
.b-kpi { background: var(--reg-sunken); border: 1px solid var(--reg-line); border-radius: 10px; padding: 8px 10px; display: flex; flex-direction: column; .b-num { font-size: 19px; font-weight: 800; } .b-lbl { font-size: 11px; color: var(--reg-ink-mute); } }
.blast-sec { display: flex; flex-direction: column; gap: 6px; }
.sec-t { font-size: 12px; font-weight: 700; color: var(--reg-ink-body); }
.node-chips { display: flex; flex-wrap: wrap; gap: 5px; }
.chip-btn { border: 0; cursor: pointer; font-size: 11px; font-weight: 600; padding: 3px 8px; border-radius: 999px; &.err { background: #ffe4e6; color: #be123c; } &.warn { background: #fef3c7; color: #92400e; } }
.rec-cards { display: flex; flex-direction: column; gap: 6px; }
.rec-card { font-size: 11.5px; line-height: 1.5; background: #f8fafc; border: 1px solid var(--reg-line); border-left: 3px solid var(--reg-brand); border-radius: 8px; padding: 7px 10px; }
.blast-empty { flex: 1; display: flex; flex-direction: column; align-items: center; justify-content: center; text-align: center; padding: 24px 10px; .empty-orb { width: 52px; height: 52px; border-radius: 999px; background: linear-gradient(135deg, #e0e7ff, #cffafe); color: #2b45c5; display: flex; align-items: center; justify-content: center; font-size: 24px; margin-bottom: 10px; } .empty-title { font-size: 13.5px; font-weight: 700; margin-bottom: 6px; } .empty-desc { font-size: 12px; line-height: 1.6; color: var(--reg-ink-mute); } }
.ce-pre { margin: 0; padding: 14px; max-height: 440px; overflow: auto; border-radius: 10px; background: #0f172a; color: #e2e8f0; font-size: 12px; }
</style>
