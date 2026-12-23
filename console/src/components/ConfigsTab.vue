<template>
  <div class="reg-card">
    <div class="cfg-head">
      <el-segmented
        v-model="subTab"
        :options="[
          { label: `配置项 (${configs.length})`, value: 'configs' },
          { label: `特性开关 (${flags.length})`, value: 'flags' },
          { label: '跨环境对比', value: 'diff' },
        ]"
      />
      <div class="cfg-head-actions">
        <template v-if="subTab === 'configs'">
          <el-button @click="exportConfigs(filteredConfigs)">导出备份</el-button>
          <el-button v-if="canWrite" @click="importVisible = true">批量导入</el-button>
          <el-button v-if="canWrite" type="primary" @click="openConfigDrawer(null)">新建配置</el-button>
        </template>
        <template v-else-if="subTab === 'flags'">
          <el-button @click="loadFlags">刷新</el-button>
          <el-button v-if="canWrite" type="primary" @click="openFlagEdit(null)">新建开关</el-button>
        </template>
      </div>
    </div>

    <!-- Segment 1: 配置项 -->
    <template v-if="subTab === 'configs'">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <button class="stat-chip" :class="{ active: encFilter === 'ALL' }" @click="encFilter = 'ALL'">
            <span class="chip-dot blue" />全部<span class="chip-count">{{ configs.length }}</span>
          </button>
          <button class="stat-chip" :class="{ active: encFilter === 'PQC' }" @click="encFilter = 'PQC'">
            <span class="chip-dot violet" />加密<span class="chip-count">{{ encryptedCount }}</span>
          </button>
          <button class="stat-chip" :class="{ active: encFilter === 'PLAIN' }" @click="encFilter = 'PLAIN'">
            <span class="chip-dot green" />标准<span class="chip-count">{{ configs.length - encryptedCount }}</span>
          </button>
          <button class="stat-chip" :class="{ active: encFilter === 'WATCHED' }" @click="encFilter = 'WATCHED'">
            <span class="chip-dot cyan" />监听中<span class="chip-count">{{ watchedCount }}</span>
          </button>
          <el-select v-model="groupFilter" style="width: 145px" placeholder="全部分组" clearable>
            <el-option label="全部分组" value="" />
            <el-option v-for="g in groupOptions" :key="g" :label="g" :value="g" />
          </el-select>
          <el-input v-model="keyword" placeholder="搜索 Data ID、说明..." clearable style="width: 220px">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
        </div>
        <div class="toolbar-actions">
          <el-button :loading="loading" @click="loadConfigs">刷新</el-button>
        </div>
      </div>

      <div v-if="selectedRows.length" class="batch-bar">
        <span>已勾选 <strong class="mono">{{ selectedRows.length }}</strong> 项</span>
        <div class="batch-btns">
          <el-button v-if="canWrite" size="small" type="primary" plain @click="openClone">克隆到其他空间</el-button>
          <el-button size="small" @click="exportConfigs(selectedRows)">导出选中</el-button>
          <el-popconfirm v-if="canWrite" :title="`确认删除选中的 ${selectedRows.length} 项配置？`" @confirm="doBatchDelete">
            <template #reference>
              <el-button size="small" type="danger" plain>批量删除</el-button>
            </template>
          </el-popconfirm>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="filteredConfigs"
        row-key="id"
        stripe
        @selection-change="(rows: ConfigItem[]) => (selectedRows = rows)"
      >
        <el-table-column type="selection" width="42" />
        <el-table-column prop="dataId" label="Data ID / 说明" min-width="250" sortable>
          <template #default="{ row }">
            <div class="cell-main">
              <div class="cell-title-row">
                <span class="cell-title mono">{{ row.dataId }}</span>
                <span v-if="row.hasGray" class="reg-pill warn" style="height: 20px; font-size: 11px">灰度 · {{ row.grayName || 'canary' }}</span>
                <button class="copy-mini" title="复制 Data ID" @click.stop="copyText(row.dataId, '已复制 Data ID')">
                  <el-icon size="13"><CopyDocument /></el-icon>
                </button>
              </div>
              <span class="cell-sub">{{ row.description || '暂无说明' }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="空间 / 分组" width="160">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="reg-pill info mono" style="width: fit-content">{{ row.namespaceId }}</span>
              <span class="cell-sub mono">{{ row.groupName }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="存储 / 格式" width="155">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 6px">
              <span v-if="row.encrypted" class="reg-pill violet">加密</span>
              <span v-else class="reg-pill neutral">标准</span>
              <span class="reg-pill mono fmt-mini" :class="getConfigFormatMeta(row.contentType).tone">
                {{ getConfigFormatMeta(row.contentType).badge }}
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="监听" width="84" align="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openConfigDrawer(row, 'watchers')">
              <span class="mono">{{ row.watcherCount ?? 0 }}</span>
            </el-button>
          </template>
        </el-table-column>
        <el-table-column label="版本" width="80" align="right">
          <template #default="{ row }">
            <span class="mono">v{{ row.revision }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="210" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" size="small" @click="openConfigDrawer(row, 'edit')">{{ canWrite ? '编辑' : '查看' }}</el-button>
              <el-button link type="primary" size="small" @click="openConfigDrawer(row, 'gray')">灰度</el-button>
              <el-button link type="primary" size="small" @click="openConfigDrawer(row, 'history')">历史</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认删除 ${row.dataId}？`" @confirm="removeConfig(row)">
                <template #reference>
                  <el-button link type="danger" size="small">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </template>

    <!-- Segment 2: 特性开关 -->
    <template v-else-if="subTab === 'flags'">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-input v-model="flagKw" placeholder="搜索开关 Key / 名称 / 绑定服务..." clearable style="width: 260px">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
        </div>
      </div>

      <el-table v-loading="loadingFlags" :data="filteredFlags" row-key="flagKey" stripe>
        <el-table-column label="特性开关" min-width="230">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="cell-title">{{ row.flagName }}</span>
              <span class="cell-sub mono">{{ row.flagKey }} · {{ row.namespaceId }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="类型 / 默认值" width="145">
          <template #default="{ row }">
            <span class="reg-pill info mono">{{ row.valueType }}</span>
            <span class="mono" style="margin-left: 6px; font-size: 12px">{{ row.defaultVariant }}</span>
          </template>
        </el-table-column>
        <el-table-column label="放量比例" width="190">
          <template #default="{ row }">
            <div class="rollout-cell">
              <div class="rollout-track"><div class="rollout-fill" :style="{ width: `${row.rolloutPercent || 0}%` }" /></div>
              <span class="mono" style="font-weight: 700; font-size: 12px">{{ row.rolloutPercent || 0 }}%</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="绑定服务" width="160">
          <template #default="{ row }">
            <button
              v-if="row.linkedService"
              class="svc-link mono"
              @click="emit('open-service', { serviceName: row.linkedService, namespaceId: row.namespaceId })"
            >
              {{ row.linkedService }}
            </button>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="84" align="center">
          <template #default="{ row }">
            <el-switch :model-value="row.enabled" :disabled="!canWrite" size="small" @change="(v: any) => quickToggleFlag(row, Boolean(v))" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" size="small" @click="openEval(row)">求值测试</el-button>
              <el-button v-if="canWrite" link type="primary" size="small" @click="openFlagEdit(row)">编辑</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认删除开关 ${row.flagKey}？`" @confirm="removeFlag(row)">
                <template #reference>
                  <el-button link type="danger" size="small">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="尚未创建特性开关" :image-size="60" />
        </template>
      </el-table>
    </template>

    <!-- Segment 3: 跨环境对比 -->
    <template v-else>
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <span class="diff-lbl">源空间</span>
          <el-select v-model="diffSrcNs" style="width: 145px">
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="`${n.namespaceName} (${n.namespaceId})`" :value="n.namespaceId" />
          </el-select>
          <span class="diff-arrow">→</span>
          <span class="diff-lbl">目标空间</span>
          <el-select v-model="diffDstNs" style="width: 145px">
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="`${n.namespaceName} (${n.namespaceId})`" :value="n.namespaceId" />
          </el-select>
          <el-input v-model="diffDataId" placeholder="可选：指定 Data ID 看键级差异" clearable style="width: 240px" />
          <el-button type="primary" :loading="loadingDiff" @click="runCrossDiff">开始对比</el-button>
        </div>
        <div v-if="diffRes" class="diff-stats">
          <span class="reg-pill err mono">缺失 {{ diffRes.missingInTarget ?? 0 }}</span>
          <span class="reg-pill info mono">多余 {{ diffRes.extraInTarget ?? 0 }}</span>
          <span class="reg-pill warn mono">漂移 {{ diffRes.drifted ?? 0 }}</span>
          <span class="reg-pill ok mono">一致 {{ diffRes.matched ?? 0 }}</span>
        </div>
      </div>

      <el-empty v-if="!diffRes" description="选择两个命名空间并点击「开始对比」查看配置差异" :image-size="60" />
      <el-table v-else :data="diffItems" size="small" stripe>
        <el-table-column prop="key" label="配置 / 键路径" min-width="250">
          <template #default="{ row }"><span class="mono">{{ row.key || row.dataId }}</span></template>
        </el-table-column>
        <el-table-column label="差异状态" width="125">
          <template #default="{ row }">
            <span class="reg-pill" :class="diffStatusClass(row.status)">{{ diffStatusLabel(row.status) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="`源 (${diffRes.sourceNamespace})`" min-width="200">
          <template #default="{ row }"><span class="mono diff-val">{{ row.sourceValue ?? row.sourceMd5 ?? '-' }}</span></template>
        </el-table-column>
        <el-table-column :label="`目标 (${diffRes.targetNamespace})`" min-width="200">
          <template #default="{ row }"><span class="mono diff-val">{{ row.targetValue ?? row.targetMd5 ?? '-' }}</span></template>
        </el-table-column>
      </el-table>
    </template>

    <!-- 宽幅配置编辑抽屉（4 页签：编辑与校验 / 灰度发布 / 历史与对比 / 监听者矩阵） -->
    <el-drawer
      v-model="drawerVisible"
      size="880px"
      style="max-width: 94vw"
      destroy-on-close
      append-to-body
      class="cfg-drawer"
    >
      <template #header>
        <div class="cfg-drawer-head">
          <span class="reg-pill info mono">{{ form.namespaceId }}</span>
          <strong class="mono" style="font-size: 16px">{{ isNewConfig ? '新建配置' : form.dataId }}</strong>
          <span class="reg-pill mono fmt-mini" :class="getConfigFormatMeta(normalizedFormat).tone">
            {{ getConfigFormatMeta(normalizedFormat).badge }}
          </span>
          <span v-if="!isNewConfig && form.encrypted" class="reg-pill violet">PQC 加密</span>
        </div>
      </template>

      <el-segmented
        v-model="drawerTab"
        :options="drawerTabOptions"
        block
        style="margin-bottom: 14px"
      />

      <!-- Drawer Tab 1: 编辑与发前校验 -->
      <div v-if="drawerTab === 'edit'" class="drawer-pane">
        <div class="form-3col">
          <el-form-item label="命名空间" label-position="top">
            <el-select v-model="form.namespaceId" :disabled="!isNewConfig" style="width: 100%">
              <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
            </el-select>
          </el-form-item>
          <el-form-item label="分组" label-position="top">
            <el-input v-model="form.groupName" :disabled="!isNewConfig" class="mono" />
          </el-form-item>
          <el-form-item label="格式" label-position="top">
            <el-select v-model="form.contentType" style="width: 100%" @change="formatManuallyPicked = true">
              <el-option
                v-for="opt in CONFIG_FORMAT_OPTIONS"
                :key="opt.value"
                :label="opt.label"
                :value="opt.value"
              />
            </el-select>
          </el-form-item>
        </div>
        <div class="form-2col">
          <el-form-item label="Data ID（输入后缀自动识别格式）" label-position="top">
            <el-input v-model="form.dataId" :disabled="!isNewConfig" class="mono" placeholder="例如：dwl-system-prod.yml / rules.json / config.toml" />
          </el-form-item>
          <el-form-item label="说明" label-position="top">
            <el-input v-model="form.description" placeholder="配置用途说明" />
          </el-form-item>
        </div>

        <ConfigCodeEditor
          ref="mainEditorRef"
          v-model="form.content"
          :format="normalizedFormat"
          :readonly="!canWrite"
          :external-issues="lintRes?.issues || []"
          height="400px"
          @save="onEditorSave"
        />

        <div class="editor-foot">
          <el-checkbox v-model="form.encrypted" :disabled="!canWrite">开启抗量子加密落库（推荐含密码/密钥配置）</el-checkbox>
          <div class="ef-right">
            <el-button :loading="linting" @click="runLint">发前语法与密钥检查</el-button>
            <el-button v-if="canWrite" type="primary" :loading="savingCfg" @click="saveConfig">发布配置</el-button>
          </div>
        </div>

        <div v-if="lintRes" class="lint-box" :class="lintRes.verdict.toLowerCase()">
          <div class="lint-head">
            <strong>校验结果：{{ lintRes.verdict === 'PASS' ? '通过' : lintRes.verdict === 'WARN' ? '存在风险提示' : '拦截（需修复）' }}</strong>
            <span class="mono">语法{{ lintRes.syntaxValid ? '正常' : '错误' }} · 疑似明文密钥 {{ lintRes.secretFindingCount }} 处</span>
          </div>
          <div v-if="lintRes.issues?.length" class="lint-list">
            <div v-for="(it, idx) in lintRes.issues" :key="idx" class="lint-item mono">
              <span class="li-sev" :class="it.severity.toLowerCase()">{{ it.severity }}</span>
              <button
                v-if="it.line > 0"
                class="li-line mono"
                title="点击跳转到对应行"
                @click="mainEditorRef?.jumpToLine(it.line)"
              >
                L{{ it.line }}
              </button>
              <span>{{ it.message }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- Drawer Tab 2: 灰度发布 -->
      <div v-else-if="drawerTab === 'gray'" v-loading="loadingGray" class="drawer-pane">
        <div class="form-2col">
          <el-form-item label="灰度标识" label-position="top">
            <el-input v-model="grayForm.grayName" placeholder="canary" />
          </el-form-item>
          <el-form-item label="匹配规则类型" label-position="top">
            <el-select v-model="grayForm.grayRuleType" style="width: 100%">
              <el-option label="按 IP / 泳道" value="IP_OR_LANE" />
              <el-option label="按百分比" value="PERCENTAGE" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item label="匹配表达式（如 lane:canary,ip:10.0.0.1 或 percentage:20）" label-position="top">
          <el-input v-model="grayForm.grayRuleExpr" class="mono" />
        </el-form-item>
        <ConfigCodeEditor
          v-model="grayForm.content"
          :format="normalizedFormat"
          :readonly="!canWrite"
          height="340px"
          @save="() => { if (canWrite) saveGray() }"
        />
        <div v-if="canWrite" class="editor-foot">
          <el-popconfirm v-if="grayExists" title="确认停止并删除灰度配置？" @confirm="stopGray">
            <template #reference>
              <el-button type="danger" plain>停止灰度</el-button>
            </template>
          </el-popconfirm>
          <span v-else />
          <div class="ef-right">
            <el-popconfirm v-if="grayExists" title="将灰度内容一键转正为正式版？" @confirm="promoteGray">
              <template #reference>
                <el-button type="success" plain>一键转全量</el-button>
              </template>
            </el-popconfirm>
            <el-button type="primary" :loading="savingGray" @click="saveGray">发布灰度</el-button>
          </div>
        </div>
      </div>

      <!-- Drawer Tab 3: 历史与对比 -->
      <div v-else-if="drawerTab === 'history'" v-loading="loadingHistory" class="drawer-pane">
        <el-table :data="historyList" size="small" stripe max-height="260">
          <el-table-column label="版本" width="76"><template #default="{ row }"><span class="mono">v{{ row.revision }}</span></template></el-table-column>
          <el-table-column prop="opType" label="操作" width="110" />
          <el-table-column prop="operator" label="操作人" width="110" />
          <el-table-column label="时间" width="165"><template #default="{ row }"><span class="mono">{{ String(row.createTime || '').replace('T', ' ').slice(0, 19) }}</span></template></el-table-column>
          <el-table-column label="操作" align="right">
            <template #default="{ row }">
              <el-button link type="primary" size="small" @click="previewDiff(row)">对比当前版</el-button>
              <el-popconfirm v-if="canWrite" :title="`确认回滚至 v${row.revision}？`" @confirm="doRollback(row.revision)">
                <template #reference>
                  <el-button link type="warning" size="small">回滚</el-button>
                </template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </el-table>

        <div v-if="diffPreview" class="lcs-box">
          <div class="lcs-head mono">
            <span>历史 v{{ diffTargetRev }} → 当前正式版</span>
            <span>+{{ diffPreview.added }} / -{{ diffPreview.removed }}</span>
          </div>
          <div class="lcs-body mono">
            <div v-for="(ln, idx) in diffPreview.lines" :key="idx" class="lcs-line" :class="ln.kind">
              <span class="ln-no">{{ ln.oldNo ?? '' }}</span>
              <span class="ln-no">{{ ln.newNo ?? '' }}</span>
              <span class="ln-mk">{{ ln.kind === 'add' ? '+' : ln.kind === 'del' ? '-' : ' ' }}</span>
              <span class="ln-txt">{{ ln.text }}</span>
            </div>
          </div>
        </div>
      </div>

      <!-- Drawer Tab 4: 监听者矩阵 -->
      <div v-else v-loading="loadingWatchers" class="drawer-pane">
        <div v-if="watchersResp" class="watcher-summary mono">
          <span class="reg-pill info">总监听 {{ watchersResp.totalWatchers }}</span>
          <span class="reg-pill ok">已同步 {{ watchersResp.syncedCount }}</span>
          <span class="reg-pill" :class="watchersResp.driftedCount > 0 ? 'warn' : 'neutral'">漂移 {{ watchersResp.driftedCount }}</span>
          <span class="muted">服务端 MD5: {{ watchersResp.serverMd5.slice(0, 12) }}</span>
        </div>
        <el-table :data="watchersResp?.watchers || []" size="small" stripe>
          <el-table-column prop="serviceName" label="服务" min-width="150">
            <template #default="{ row }"><span class="mono">{{ row.serviceName || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="clientIp" label="客户端 IP" width="140">
            <template #default="{ row }"><span class="mono">{{ row.clientIp || '-' }}</span></template>
          </el-table-column>
          <el-table-column prop="lane" label="泳道" width="90">
            <template #default="{ row }"><span class="mono">{{ row.lane || 'stable' }}</span></template>
          </el-table-column>
          <el-table-column label="一致性" width="100">
            <template #default="{ row }">
              <span class="reg-pill" :class="row.syncState === 'SYNCED' ? 'ok' : row.syncState === 'DRIFTED' ? 'warn' : 'neutral'">
                {{ row.syncState === 'SYNCED' ? '已同步' : row.syncState === 'DRIFTED' ? '漂移' : '未知' }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="客户端 MD5" width="120">
            <template #default="{ row }"><span class="mono">{{ (row.appliedMd5 || '').slice(0, 10) || '-' }}</span></template>
          </el-table-column>
        </el-table>
      </div>
    </el-drawer>

    <!-- 批量克隆弹窗 -->
    <el-dialog v-model="cloneVisible" title="批量克隆配置到目标空间" width="440px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="目标命名空间">
          <el-select v-model="cloneTargetNs" style="width: 100%">
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="`${n.namespaceName} (${n.namespaceId})`" :value="n.namespaceId" />
          </el-select>
        </el-form-item>
        <el-form-item label="冲突策略">
          <el-radio-group v-model="clonePolicy">
            <el-radio value="SKIP">跳过已存在</el-radio>
            <el-radio value="OVERWRITE">覆盖已存在</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="cloneVisible = false">取消</el-button>
        <el-button type="primary" :loading="cloning" @click="submitClone">确认克隆</el-button>
      </template>
    </el-dialog>

    <!-- 批量导入弹窗 -->
    <el-dialog v-model="importVisible" title="批量导入配置 (JSON 数组)" width="680px" align-center append-to-body destroy-on-close>
      <ConfigCodeEditor v-model="importJson" format="json" height="280px" />
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button type="primary" :loading="importing" @click="submitImport">导入</el-button>
      </template>
    </el-dialog>

    <!-- 特性开关编辑弹窗 -->
    <el-dialog v-model="flagVisible" :title="flagForm.isEdit ? '编辑特性开关' : '新建特性开关'" width="520px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <div class="form-2col">
          <el-form-item label="开关 Key">
            <el-input v-model="flagForm.flagKey" :disabled="flagForm.isEdit" class="mono" placeholder="new_checkout_ui" />
          </el-form-item>
          <el-form-item label="显示名称">
            <el-input v-model="flagForm.flagName" placeholder="新版结算界面" />
          </el-form-item>
        </div>
        <div class="form-2col">
          <el-form-item label="值类型">
            <el-select v-model="flagForm.valueType" style="width: 100%">
              <el-option label="BOOLEAN" value="BOOLEAN" />
              <el-option label="STRING" value="STRING" />
              <el-option label="NUMBER" value="NUMBER" />
              <el-option label="JSON" value="JSON" />
            </el-select>
          </el-form-item>
          <el-form-item label="绑定微服务（可选）">
            <el-input v-model="flagForm.linkedService" class="mono" placeholder="dwl-system" />
          </el-form-item>
        </div>
        <el-form-item :label="`百分比放量：${flagForm.rolloutPercent}%`">
          <el-slider v-model="flagForm.rolloutPercent" :min="0" :max="100" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="flagForm.description" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="flagVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFlag" @click="saveFlag">保存</el-button>
      </template>
    </el-dialog>

    <!-- 特性开关求值测试弹窗 -->
    <el-dialog v-model="evalVisible" :title="`求值测试 · ${evalTarget?.flagKey || ''}`" width="460px" align-center append-to-body destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="Targeting Key（如 userId / tenantId）">
          <el-input v-model="evalKey" class="mono" />
        </el-form-item>
        <el-button type="primary" :loading="evaluating" @click="runEval">执行求值</el-button>
      </el-form>
      <pre v-if="evalResult" class="eval-pre mono">{{ JSON.stringify(evalResult, null, 2) }}</pre>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { CopyDocument, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import {
  registryApi,
  type ConfigHistory,
  type ConfigItem,
  type ConfigLintResult,
  type ConfigWatchersResp,
  type FeatureFlagItem,
  type NamespaceItem,
} from '../api/registry'
import { computeLcsDiff, type DiffResult } from '../utils/diff'
import {
  CONFIG_FORMAT_OPTIONS,
  getConfigFormatMeta,
  inferFormatFromDataId,
  normalizeConfigFormat,
  type ConfigFormat,
} from '../utils/configFormats'
import ConfigCodeEditor from './ConfigCodeEditor.vue'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  initialKeyword?: string
  initialSubTab?: string
  initialOpenConfig?: { namespaceId: string; groupName: string; dataId: string; isNew?: boolean } | null
  canWrite: boolean
  refreshTick?: number
}>()

const emit = defineEmits<{
  (e: 'open-service', payload: { serviceName: string; namespaceId: string }): void
  (e: 'consumed-open-config'): void
}>()

const subTab = ref<'configs' | 'flags' | 'diff'>(
  props.initialSubTab === 'flags' ? 'flags' : props.initialSubTab === 'diff' ? 'diff' : 'configs'
)

// Configs state
const loading = ref(false)
const configs = ref<ConfigItem[]>([])
const encFilter = ref<'ALL' | 'PQC' | 'PLAIN' | 'WATCHED'>('ALL')
const groupFilter = ref('')
const keyword = ref(props.initialKeyword || '')
const selectedRows = ref<ConfigItem[]>([])

const groupOptions = computed(() => Array.from(new Set(configs.value.map(c => c.groupName).filter(Boolean))).sort())
const encryptedCount = computed(() => configs.value.filter(c => c.encrypted).length)
const watchedCount = computed(() => configs.value.filter(c => (c.watcherCount ?? 0) > 0).length)
const filteredConfigs = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return configs.value.filter(c => {
    if (groupFilter.value && c.groupName !== groupFilter.value) return false
    if (encFilter.value === 'PQC' && !c.encrypted) return false
    if (encFilter.value === 'PLAIN' && c.encrypted) return false
    if (encFilter.value === 'WATCHED' && (c.watcherCount ?? 0) <= 0) return false
    if (kw && !`${c.dataId} ${c.description || ''} ${c.updateBy || ''}`.toLowerCase().includes(kw)) return false
    return true
  })
})

// Config drawer state
const drawerVisible = ref(false)
const drawerTab = ref<'edit' | 'gray' | 'history' | 'watchers'>('edit')
const isNewConfig = ref(false)
const formatManuallyPicked = ref(false)
const mainEditorRef = ref<InstanceType<typeof ConfigCodeEditor> | null>(null)
const savingCfg = ref(false)
const linting = ref(false)
const lintRes = ref<ConfigLintResult | null>(null)
const form = reactive({
  namespaceId: 'prod',
  groupName: 'DEFAULT_GROUP',
  dataId: '',
  contentType: 'yaml' as ConfigFormat,
  description: '',
  content: '',
  encrypted: false,
})
const normalizedFormat = computed<ConfigFormat>(() => normalizeConfigFormat(form.contentType))

function onEditorSave() {
  if (props.canWrite && !savingCfg.value) {
    saveConfig()
  }
}

const loadingGray = ref(false)
const savingGray = ref(false)
const grayExists = ref(false)
const grayForm = reactive({
  grayName: 'canary',
  grayRuleType: 'IP_OR_LANE',
  grayRuleExpr: 'lane:canary',
  content: '',
})

const loadingHistory = ref(false)
const historyList = ref<ConfigHistory[]>([])
const diffPreview = ref<DiffResult | null>(null)
const diffTargetRev = ref(0)

const loadingWatchers = ref(false)
const watchersResp = ref<ConfigWatchersResp | null>(null)

const drawerTabOptions = computed(() =>
  isNewConfig.value
    ? [{ label: '编辑与校验', value: 'edit' }]
    : [
        { label: '编辑与校验', value: 'edit' },
        { label: '灰度发布', value: 'gray' },
        { label: '历史与对比', value: 'history' },
        { label: '监听者矩阵', value: 'watchers' },
      ]
)

// Clone & Import
const cloneVisible = ref(false)
const cloneTargetNs = ref('prod')
const clonePolicy = ref<'SKIP' | 'OVERWRITE'>('SKIP')
const cloning = ref(false)
const importVisible = ref(false)
const importJson = ref('')
const importing = ref(false)

// Flags
const loadingFlags = ref(false)
const flags = ref<FeatureFlagItem[]>([])
const flagKw = ref('')
const filteredFlags = computed(() => {
  const kw = flagKw.value.trim().toLowerCase()
  return flags.value.filter(f => !kw || `${f.flagKey} ${f.flagName} ${f.linkedService || ''}`.toLowerCase().includes(kw))
})
const flagVisible = ref(false)
const savingFlag = ref(false)
const flagForm = reactive({
  isEdit: false,
  namespaceId: 'prod',
  flagKey: '',
  flagName: '',
  valueType: 'BOOLEAN' as FeatureFlagItem['valueType'],
  linkedService: '',
  rolloutPercent: 0,
  description: '',
  enabled: true,
})
const evalVisible = ref(false)
const evalTarget = ref<FeatureFlagItem | null>(null)
const evalKey = ref('user-1001')
const evaluating = ref(false)
const evalResult = ref<any>(null)

// Cross-env diff
const diffSrcNs = ref('dev')
const diffDstNs = ref('prod')
const diffDataId = ref('')
const loadingDiff = ref(false)
const diffRes = ref<Record<string, any> | null>(null)
const diffItems = computed(() => (diffRes.value?.items || diffRes.value?.rows || []) as Array<Record<string, any>>)

watch(() => props.globalNs, () => { loadConfigs(); loadFlags() })
watch(() => props.initialSubTab, (v) => {
  if (v === 'flags' || v === 'diff' || v === 'configs') subTab.value = v
})
watch(() => props.initialKeyword, (v) => { if (v !== undefined) keyword.value = v })
watch(() => props.refreshTick, () => { loadConfigs(); loadFlags() })
watch(drawerTab, (t) => {
  if (!drawerVisible.value || isNewConfig.value) return
  if (t === 'gray') loadGray()
  if (t === 'history') loadHistory()
  if (t === 'watchers') loadWatchers()
})
watch(() => form.dataId, (did) => {
  if (!drawerVisible.value || !isNewConfig.value || formatManuallyPicked.value) return
  const inferred = inferFormatFromDataId(did)
  if (inferred) form.contentType = inferred
})
watch(() => props.initialOpenConfig, async (req) => {
  if (!req) return
  subTab.value = 'configs'
  if (req.isNew) {
    isNewConfig.value = true
    formatManuallyPicked.value = false
    lintRes.value = null
    form.namespaceId = req.namespaceId || props.globalNs || 'prod'
    form.groupName = req.groupName || 'DEFAULT_GROUP'
    form.dataId = req.dataId
    form.contentType = inferFormatFromDataId(req.dataId) || 'yaml'
    form.description = ''
    form.content = ''
    form.encrypted = false
    drawerTab.value = 'edit'
    drawerVisible.value = true
  } else {
    await openConfigDrawer({
      namespaceId: req.namespaceId,
      groupName: req.groupName,
      dataId: req.dataId,
    } as ConfigItem, 'edit')
  }
  emit('consumed-open-config')
}, { immediate: true })

async function loadConfigs() {
  loading.value = true
  try {
    configs.value = await registryApi.listConfigs(props.globalNs, '', '', true)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载配置列表失败')
  } finally {
    loading.value = false
  }
}

async function loadFlags() {
  loadingFlags.value = true
  try {
    flags.value = await registryApi.listFlags(props.globalNs, '')
  } catch (e: any) {
    ElMessage.error(e?.message || '加载特性开关失败')
  } finally {
    loadingFlags.value = false
  }
}

async function openConfigDrawer(row: ConfigItem | null, tab: 'edit' | 'gray' | 'history' | 'watchers' = 'edit') {
  lintRes.value = null
  diffPreview.value = null
  if (!row) {
    isNewConfig.value = true
    formatManuallyPicked.value = false
    form.namespaceId = props.globalNs || 'prod'
    form.groupName = 'DEFAULT_GROUP'
    form.dataId = ''
    form.contentType = 'yaml'
    form.description = ''
    form.content = ''
    form.encrypted = false
    drawerTab.value = 'edit'
    drawerVisible.value = true
    return
  }
  isNewConfig.value = false
  formatManuallyPicked.value = true
  drawerTab.value = tab
  drawerVisible.value = true
  try {
    const detail = await registryApi.getConfigDetail(row.namespaceId, row.groupName, row.dataId, !props.canWrite)
    form.namespaceId = detail.namespaceId
    form.groupName = detail.groupName
    form.dataId = detail.dataId
    form.contentType = normalizeConfigFormat(detail.contentType)
    form.description = detail.description || ''
    form.content = detail.content || ''
    form.encrypted = Boolean(detail.encrypted)
  } catch (e: any) {
    ElMessage.error(e?.message || '读取配置详情失败')
  }
  if (tab === 'gray') loadGray()
  if (tab === 'history') loadHistory()
  if (tab === 'watchers') loadWatchers()
}

async function runLint() {
  linting.value = true
  try {
    lintRes.value = await registryApi.lintConfig({
      content: form.content,
      contentType: form.contentType,
      encrypted: form.encrypted,
    })
  } catch (e: any) {
    ElMessage.error(e?.message || '校验失败')
  } finally {
    linting.value = false
  }
}

async function saveConfig() {
  if (!form.dataId.trim()) {
    ElMessage.warning('请填写 Data ID')
    return
  }
  savingCfg.value = true
  try {
    await registryApi.publishConfig({
      namespaceId: form.namespaceId,
      groupName: form.groupName.trim() || 'DEFAULT_GROUP',
      dataId: form.dataId.trim(),
      content: form.content,
      contentType: form.contentType,
      description: form.description,
      changeSummary: isNewConfig.value ? '新建配置' : '控制台更新配置',
      encrypted: form.encrypted,
    })
    ElMessage.success('配置已发布')
    isNewConfig.value = false
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '发布失败')
  } finally {
    savingCfg.value = false
  }
}

async function removeConfig(row: ConfigItem) {
  try {
    await registryApi.deleteConfig(row.namespaceId, row.groupName, row.dataId)
    ElMessage.success('已删除配置')
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

async function loadGray() {
  loadingGray.value = true
  try {
    const g = await registryApi.getConfigGray(form.namespaceId, form.groupName, form.dataId)
    if (g) {
      grayExists.value = true
      grayForm.grayName = g.grayName || 'canary'
      grayForm.grayRuleType = g.grayRuleType || 'IP_OR_LANE'
      grayForm.grayRuleExpr = g.grayRuleExpr || ''
      grayForm.content = g.content || form.content
    } else {
      grayExists.value = false
      grayForm.grayName = 'canary'
      grayForm.grayRuleType = 'IP_OR_LANE'
      grayForm.grayRuleExpr = 'lane:canary'
      grayForm.content = form.content
    }
  } catch {
    grayExists.value = false
  } finally {
    loadingGray.value = false
  }
}

async function saveGray() {
  savingGray.value = true
  try {
    await registryApi.publishConfigGray({
      namespaceId: form.namespaceId,
      groupName: form.groupName,
      dataId: form.dataId,
      grayName: grayForm.grayName.trim() || 'canary',
      grayRuleType: grayForm.grayRuleType,
      grayRuleExpr: grayForm.grayRuleExpr.trim(),
      content: grayForm.content,
      contentType: form.contentType,
      encrypted: form.encrypted,
      enabled: true,
    })
    grayExists.value = true
    ElMessage.success('灰度配置已发布')
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '发布灰度失败')
  } finally {
    savingGray.value = false
  }
}

async function promoteGray() {
  try {
    await registryApi.promoteConfigGray(form.namespaceId, form.groupName, form.dataId)
    ElMessage.success('灰度已转全量')
    grayExists.value = false
    await loadConfigs()
    drawerTab.value = 'edit'
  } catch (e: any) {
    ElMessage.error(e?.message || '转全量失败')
  }
}

async function stopGray() {
  try {
    await registryApi.stopConfigGray(form.namespaceId, form.groupName, form.dataId)
    ElMessage.success('已停止灰度')
    grayExists.value = false
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '停止灰度失败')
  }
}

async function loadHistory() {
  loadingHistory.value = true
  try {
    historyList.value = await registryApi.listConfigHistory(form.namespaceId, form.groupName, form.dataId)
  } finally {
    loadingHistory.value = false
  }
}

function previewDiff(row: ConfigHistory) {
  diffTargetRev.value = row.revision
  diffPreview.value = computeLcsDiff(row.content || '', form.content || '')
}

async function doRollback(rev: number) {
  try {
    await registryApi.rollbackConfig({
      namespaceId: form.namespaceId,
      groupName: form.groupName,
      dataId: form.dataId,
      targetRevision: rev,
    })
    ElMessage.success(`已回滚至 v${rev}`)
    await loadConfigs()
    await loadHistory()
  } catch (e: any) {
    ElMessage.error(e?.message || '回滚失败')
  }
}

async function loadWatchers() {
  loadingWatchers.value = true
  try {
    watchersResp.value = await registryApi.listConfigWatchers(form.namespaceId, form.groupName, form.dataId)
  } finally {
    loadingWatchers.value = false
  }
}

function openClone() {
  cloneTargetNs.value = props.namespaces.find(n => n.namespaceId !== props.globalNs)?.namespaceId || 'prod'
  cloneVisible.value = true
}

async function submitClone() {
  cloning.value = true
  try {
    const res = await registryApi.cloneConfigs({
      targetNamespaceId: cloneTargetNs.value,
      policy: clonePolicy.value,
      items: selectedRows.value.map(r => ({ namespaceId: r.namespaceId, groupName: r.groupName, dataId: r.dataId })),
    })
    cloneVisible.value = false
    ElMessage.success(`已克隆 ${res.cloned} 项，跳过 ${res.skipped} 项`)
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '克隆失败')
  } finally {
    cloning.value = false
  }
}

async function doBatchDelete() {
  try {
    const res = await registryApi.batchDeleteConfigs(
      selectedRows.value.map(r => ({ namespaceId: r.namespaceId, groupName: r.groupName, dataId: r.dataId }))
    )
    ElMessage.success(`已删除 ${res.deleted} 项`)
    selectedRows.value = []
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '批量删除失败')
  }
}

async function submitImport() {
  try {
    const parsed = JSON.parse(importJson.value)
    if (!Array.isArray(parsed)) throw new Error('请输入 JSON 数组')
    importing.value = true
    const res = await registryApi.batchImportConfigs(parsed)
    importVisible.value = false
    importJson.value = ''
    ElMessage.success(`已导入 ${res.imported} 项配置`)
    await loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '导入失败')
  } finally {
    importing.value = false
  }
}

function exportConfigs(list: ConfigItem[]) {
  const blob = new Blob([JSON.stringify(list, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `xingshu-configs-${props.globalNs || 'all'}.json`
  a.click()
  URL.revokeObjectURL(url)
}

function openFlagEdit(row: FeatureFlagItem | null) {
  flagForm.isEdit = Boolean(row)
  flagForm.namespaceId = row?.namespaceId || props.globalNs || 'prod'
  flagForm.flagKey = row?.flagKey || ''
  flagForm.flagName = row?.flagName || ''
  flagForm.valueType = row?.valueType || 'BOOLEAN'
  flagForm.linkedService = row?.linkedService || ''
  flagForm.rolloutPercent = row?.rolloutPercent ?? 0
  flagForm.description = row?.description || ''
  flagForm.enabled = row ? row.enabled : true
  flagVisible.value = true
}

async function saveFlag() {
  if (!flagForm.flagKey.trim() || !flagForm.flagName.trim()) {
    ElMessage.warning('请填写开关 Key 与名称')
    return
  }
  savingFlag.value = true
  try {
    await registryApi.saveFlag({
      namespaceId: flagForm.namespaceId,
      flagKey: flagForm.flagKey.trim(),
      flagName: flagForm.flagName.trim(),
      valueType: flagForm.valueType,
      linkedService: flagForm.linkedService.trim(),
      rolloutPercent: flagForm.rolloutPercent,
      description: flagForm.description,
      enabled: flagForm.enabled,
    })
    flagVisible.value = false
    ElMessage.success('特性开关已保存')
    await loadFlags()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    savingFlag.value = false
  }
}

async function quickToggleFlag(row: FeatureFlagItem, enabled: boolean) {
  try {
    await registryApi.saveFlag({ ...row, enabled })
    ElMessage.success(enabled ? '已开启' : '已关闭')
    await loadFlags()
  } catch (e: any) {
    ElMessage.error(e?.message || '更新失败')
  }
}

async function removeFlag(row: FeatureFlagItem) {
  try {
    await registryApi.deleteFlag(row.namespaceId, row.flagKey)
    ElMessage.success('已删除开关')
    await loadFlags()
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败')
  }
}

function openEval(row: FeatureFlagItem) {
  evalTarget.value = row
  evalResult.value = null
  evalVisible.value = true
}

async function runEval() {
  if (!evalTarget.value) return
  evaluating.value = true
  try {
    evalResult.value = await registryApi.evaluateFlag({
      namespaceId: evalTarget.value.namespaceId,
      flagKey: evalTarget.value.flagKey,
      targetingKey: evalKey.value.trim() || 'anonymous',
    })
  } catch (e: any) {
    ElMessage.error(e?.message || '求值失败')
  } finally {
    evaluating.value = false
  }
}

async function runCrossDiff() {
  loadingDiff.value = true
  try {
    diffRes.value = await registryApi.crossDiffConfigs(
      diffSrcNs.value, diffDstNs.value, 'DEFAULT_GROUP', diffDataId.value.trim()
    )
  } catch (e: any) {
    ElMessage.error(e?.message || '跨环境对比失败')
  } finally {
    loadingDiff.value = false
  }
}

function diffStatusClass(s: string) {
  if (s === 'MISSING_IN_TARGET') return 'err'
  if (s === 'EXTRA_IN_TARGET') return 'info'
  if (s === 'VALUE_DRIFTED') return 'warn'
  return 'ok'
}
function diffStatusLabel(s: string) {
  if (s === 'MISSING_IN_TARGET') return '目标缺失'
  if (s === 'EXTRA_IN_TARGET') return '目标多余'
  if (s === 'VALUE_DRIFTED') return '值漂移'
  return '一致'
}

async function copyText(text: string, msg: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(msg)
  } catch {}
}

onMounted(() => {
  loadConfigs()
  loadFlags()
  if (props.namespaces.length >= 2) {
    diffSrcNs.value = props.namespaces[0].namespaceId
    diffDstNs.value = props.namespaces[1].namespaceId
  }
})
</script>

<style scoped lang="scss">
.cfg-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.cfg-head-actions {
  display: flex;
  gap: 8px;
}
.batch-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 9px 14px;
  margin-bottom: 12px;
  border-radius: 10px;
  background: var(--reg-brand-wash);
  font-size: 13px;
}
.batch-btns { display: flex; gap: 8px; }
.rollout-cell { display: flex; align-items: center; gap: 8px; }
.rollout-track { flex: 1; height: 6px; border-radius: 999px; background: var(--reg-sunken); overflow: hidden; }
.rollout-fill { height: 100%; background: var(--reg-brand-accent); border-radius: 999px; }
.svc-link {
  border: 1px solid var(--reg-line);
  border-radius: 999px;
  background: var(--reg-sunken);
  color: var(--reg-brand-deep);
  padding: 2px 9px;
  font-size: 12px;
  cursor: pointer;
  &:hover { border-color: var(--reg-brand-accent); background: var(--reg-brand-wash); }
}
.diff-lbl { font-size: 12.5px; color: var(--reg-ink-mute); font-weight: 600; }
.diff-arrow { color: var(--reg-ink-mute); font-weight: 700; }
.diff-stats { display: flex; gap: 6px; flex-wrap: wrap; }
.diff-val { font-size: 12px; color: var(--reg-ink-body); }
.cfg-drawer-head { display: flex; align-items: center; gap: 10px; }
.drawer-pane { display: flex; flex-direction: column; gap: 12px; }
.form-2col { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.form-3col { display: grid; grid-template-columns: 1fr 1fr 220px; gap: 12px; }
.fmt-mini { height: 20px; padding: 0 7px; font-size: 10.5px; font-weight: 700; }
.mono-editor :deep(textarea) { font-family: var(--reg-font-mono); font-size: 12.5px; line-height: 1.55; }
.li-line {
  border: none;
  background: rgba(43, 69, 197, 0.1);
  color: #1d4ed8;
  border-radius: 4px;
  padding: 0 5px;
  font-size: 11px;
  font-weight: 700;
  cursor: pointer;
  &:hover { background: rgba(43, 69, 197, 0.2); }
}
.editor-foot { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.ef-right { display: flex; gap: 8px; }
.lint-box {
  border-radius: 10px;
  padding: 12px 14px;
  border: 1px solid var(--reg-line);
  font-size: 12.5px;
  &.pass { background: #effaf4; border-color: #bce8cf; color: #0e5a36; }
  &.warn { background: #fff8ea; border-color: #f5d896; color: #7a4c00; }
  &.blocked { background: #fdebed; border-color: #f5b9c0; color: #a81b29; }
}
.lint-head { display: flex; justify-content: space-between; align-items: center; margin-bottom: 6px; }
.lint-list { display: flex; flex-direction: column; gap: 4px; }
.lint-item { display: flex; gap: 8px; font-size: 12px; }
.li-sev { font-weight: 700; &.error { color: #b91c1c; } &.warn { color: #92400e; } }
.lcs-box { border: 1px solid var(--reg-line); border-radius: 10px; overflow: hidden; }
.lcs-head { display: flex; justify-content: space-between; padding: 8px 12px; background: var(--reg-sunken); font-size: 12px; font-weight: 600; }
.lcs-body { max-height: 280px; overflow: auto; font-size: 12px; }
.lcs-line {
  display: grid;
  grid-template-columns: 36px 36px 16px 1fr;
  padding: 1px 8px;
  white-space: pre;
  &.add { background: #e6f9ed; color: #065f46; }
  &.del { background: #fee2e2; color: #991b1b; }
}
.ln-no { color: #94a3b8; text-align: right; padding-right: 6px; user-select: none; }
.watcher-summary { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.eval-pre { margin-top: 12px; padding: 12px; border-radius: 10px; background: #0f172a; color: #e2e8f0; font-size: 12px; overflow: auto; }
.muted { color: var(--reg-ink-mute); }
</style>
