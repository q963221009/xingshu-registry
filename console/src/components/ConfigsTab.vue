<template>
  <div class="reg-card">
    <!-- 顶部状态摘要过滤带 -->
    <div class="stat-strip">
      <button class="stat-chip" :class="{ active: encFilter === 'ALL' }" @click="encFilter = 'ALL'; page = 1">
        <span class="chip-dot blue" />全部配置<span class="chip-count">{{ configs.length }}</span>
      </button>
      <button class="stat-chip" :class="{ active: encFilter === 'PQC' }" @click="encFilter = 'PQC'; page = 1">
        <span class="chip-dot violet" />PQC 抗量子加密<span class="chip-count">{{ encryptedCount }}</span>
      </button>
      <button class="stat-chip" :class="{ active: encFilter === 'PLAIN' }" @click="encFilter = 'PLAIN'; page = 1">
        <span class="chip-dot green" />标准存储<span class="chip-count">{{ configs.length - encryptedCount }}</span>
      </button>
      <button class="stat-chip" :class="{ active: encFilter === 'WATCHED' }" @click="encFilter = 'WATCHED'; page = 1">
        <span class="chip-dot cyan" />活跃监听中<span class="chip-count">{{ watchedCount }}</span>
      </button>
    </div>

    <!-- 工具栏 -->
    <div class="list-toolbar">
      <div class="toolbar-filters">
        <el-select :model-value="globalNs" style="width: 150px" @change="onNsChange">
          <el-option label="全部命名空间" value="" />
          <el-option
            v-for="item in namespaces"
            :key="item.namespaceId"
            :label="item.namespaceName"
            :value="item.namespaceId"
          />
        </el-select>
        <el-select v-model="groupFilter" style="width: 155px" placeholder="全部分组" clearable @change="page = 1">
          <el-option label="全部分组" value="" />
          <el-option v-for="g in groupOptions" :key="g" :label="g" :value="g" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索 Data ID、说明或操作人..."
          clearable
          style="width: 240px"
          @input="page = 1"
          @keyup.enter="loadConfigs"
          @clear="loadConfigs"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <div class="toolbar-actions">
        <el-button @click="exportConfigs(filteredConfigs)">导出备份</el-button>
        <el-button v-if="canWrite" @click="importVisible = true">批量导入</el-button>
        <el-button v-if="canWrite" type="primary" @click="openEditor(null)">新建配置</el-button>
      </div>
    </div>

    <!-- 多选批量操作条 -->
    <div v-if="selectedRows.length" class="batch-bar">
      <div class="batch-left">
        <span>已勾选 <strong class="mono">{{ selectedRows.length }}</strong> 项配置</span>
        <el-button link size="small" @click="clearSelection">清空勾选</el-button>
      </div>
      <div class="batch-right">
        <el-button v-if="canWrite" size="small" type="primary" plain @click="openClone(selectedRows)">批量克隆到空间</el-button>
        <el-button size="small" @click="exportConfigs(selectedRows)">导出选中项</el-button>
        <el-popconfirm v-if="canWrite" :title="`确认批量删除选中的 ${selectedRows.length} 项配置？此操作不可撤销`" @confirm="doBatchDelete">
          <template #reference>
            <el-button size="small" type="danger" plain>批量删除</el-button>
          </template>
        </el-popconfirm>
      </div>
    </div>

    <!-- 主配置表格 -->
    <el-table
      ref="tableRef"
      v-loading="loading"
      :data="pagedConfigs"
      row-key="id"
      stripe
      @selection-change="(rows: ConfigItem[]) => (selectedRows = rows)"
    >
      <el-table-column type="selection" width="44" />

      <el-table-column prop="dataId" label="Data ID / 说明" min-width="250" sortable>
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-title mono" :title="row.dataId">{{ row.dataId }}</span>
              <span v-if="row.hasGray" class="reg-pill amber mono" style="height: 20px; font-size: 10.5px">
                灰度 · {{ row.grayName || 'canary' }}
              </span>
              <button class="copy-mini" title="复制 Data ID" @click.stop="copyText(row.dataId, '已复制 Data ID')">
                <el-icon size="13"><CopyDocument /></el-icon>
              </button>
            </div>
            <span class="cell-sub" :title="row.description">{{ row.description || '暂无说明' }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="空间 / 分组" width="165">
        <template #default="{ row }">
          <div class="cell-main">
            <span class="reg-pill info mono" style="width: fit-content">{{ row.namespaceId }}</span>
            <span class="cell-sub mono">{{ row.groupName }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="存储与格式" width="160">
        <template #default="{ row }">
          <div class="store-badges">
            <span v-if="row.encrypted" class="reg-pill violet"><i class="dot" />PQC 加密</span>
            <span v-else class="reg-pill neutral">标准</span>
            <span class="fmt-tag mono">{{ row.contentType }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="watcherCount" label="实时监听" width="112" align="right" sortable>
        <template #default="{ row }">
          <button
            class="reg-pill mono watcher-btn"
            :class="(row.watcherCount || 0) > 0 ? 'ok' : 'neutral'"
            title="点击查看实时监听客户端与 MD5 一致性矩阵"
            @click="openWatchers(row)"
          >
            {{ row.watcherCount || 0 }} 客户端
          </button>
        </template>
      </el-table-column>

      <el-table-column prop="revision" label="版本 / MD5" width="145" align="right" sortable>
        <template #default="{ row }">
          <div class="cell-main" style="align-items: flex-end">
            <span class="mono" style="font-weight: 700; font-size: 13px">v{{ row.revision }}</span>
            <span class="cell-sub mono">{{ (row.md5 || '').slice(0, 10) }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="updateTime" label="最近更新" width="165" sortable>
        <template #default="{ row }">
          <div class="cell-main">
            <span style="font-size: 12.5px; font-weight: 600; color: var(--reg-ink-body)">{{ row.updateBy || '-' }}</span>
            <span class="cell-sub mono">{{ formatTimeStr(row.updateTime) }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="185" fixed="right" align="right">
        <template #default="{ row }">
          <div class="row-actions">
            <el-button link type="primary" @click="openEditor(row)">{{ canWrite ? '编辑' : '查看' }}</el-button>
            <el-button link type="primary" @click="openHistory(row)">历史Diff</el-button>
            <el-dropdown trigger="click" @command="(c: string) => onRowCommand(c, row)">
              <el-button link type="primary">更多</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="canWrite" command="gray">灰度发布 (Canary)</el-dropdown-item>
                  <el-dropdown-item command="watchers">监听者 MD5 一致性</el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="clone">克隆到其他空间</el-dropdown-item>
                  <el-dropdown-item command="download">下载配置文件</el-dropdown-item>
                  <el-dropdown-item command="copyKey">复制完整标识</el-dropdown-item>
                  <el-dropdown-item v-if="canWrite" command="delete" divided style="color: #be2132">删除配置</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="当前筛选条件下暂无配置项" :image-size="64" />
      </template>
    </el-table>

    <!-- 底部分页条 -->
    <div class="table-footer">
      <span class="footer-meta mono">共 {{ filteredConfigs.length }} 项配置（全部 {{ configs.length }}）</span>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="pageSize"
        :total="filteredConfigs.length"
        :page-sizes="[10, 20, 50, 100]"
        layout="sizes, prev, pager, next"
        size="small"
        background
      />
    </div>

    <!-- 居中模态框：专业配置编辑器（行号 + 语法校验 + 发前 Diff 预览） -->
    <el-dialog
      v-model="editorVisible"
      :title="editor.isEdit ? `配置编辑 · ${editor.dataId}` : '新建配置'"
      :width="editorFullscreen ? '94vw' : '940px'"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="editor-grid">
        <el-select v-model="editor.namespaceId" :disabled="editor.isEdit" placeholder="命名空间">
          <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
        </el-select>
        <el-input v-model="editor.groupName" :disabled="editor.isEdit" placeholder="分组 DEFAULT_GROUP" />
        <el-input v-model="editor.dataId" :disabled="editor.isEdit" placeholder="Data ID，例如 dwl-system.yml" />
        <el-select v-model="editor.contentType">
          <el-option label="YAML" value="yaml" />
          <el-option label="Properties" value="properties" />
          <el-option label="JSON" value="json" />
          <el-option label="Text" value="text" />
        </el-select>
      </div>

      <div class="editor-toolbar">
        <div class="et-left">
          <span class="reg-pill" :class="syntaxStatus.level === 'ok' ? 'ok' : syntaxStatus.level === 'warn' ? 'warn' : 'err'">
            <i class="dot" />{{ syntaxStatus.message }}
          </span>
          <span v-if="editor.isEdit" class="reg-pill info mono">监听 {{ editor.watcherCount }} 客户端</span>
        </div>
        <div class="et-right">
          <el-button v-if="editor.contentType === 'json' && !editor.maskPreview" size="small" text @click="formatJson">格式化 JSON</el-button>
          <el-button v-if="!editor.maskPreview" size="small" text @click="trimTrailingSpaces">清理尾随空格</el-button>
          <el-button size="small" text @click="copyText(editor.content, '已复制配置正文')">复制正文</el-button>
          <el-button
            v-if="editor.isEdit && !editor.maskPreview"
            size="small"
            :type="editorDiffMode ? 'primary' : 'default'"
            plain
            @click="editorDiffMode = !editorDiffMode"
          >
            {{ editorDiffMode ? '返回编辑' : `变更对比 (+${editorDiff.added}/-${editorDiff.removed})` }}
          </el-button>
          <el-button size="small" text @click="editorFullscreen = !editorFullscreen">
            {{ editorFullscreen ? '收起宽度' : '加宽编辑' }}
          </el-button>
        </div>
      </div>

      <div class="editor-switches">
        <el-switch
          v-if="canWrite"
          v-model="editor.encrypted"
          active-text="ML-KEM-768 抗量子加密落库"
          inactive-text="标准落库"
        />
        <el-switch
          v-if="editor.isEdit && canWrite"
          v-model="editor.maskPreview"
          active-text="脱敏只读"
          inactive-text="明文编辑"
          @change="reloadEditorContent"
        />
      </div>

      <!-- 编辑视图（带实时行号）或 发前 LCS Diff 视图 -->
      <div v-if="!editorDiffMode" class="code-shell" :class="{ tall: editorFullscreen }">
        <div ref="gutterRef" class="line-gutter mono" aria-hidden="true">
          <div v-for="n in editorLineCount" :key="n" class="ln">{{ n }}</div>
        </div>
        <textarea
          ref="textareaRef"
          v-model="editor.content"
          class="code-textarea mono"
          :readonly="editor.maskPreview || !canWrite"
          spellcheck="false"
          placeholder="在此输入配置内容（支持 Tab 自动转 2 空格）..."
          @scroll="syncGutterScroll"
          @keydown.tab.prevent="insertTwoSpaces"
        />
      </div>

      <div v-else class="diff-shell" :class="{ tall: editorFullscreen }">
        <div class="diff-head mono">
          <span>发前变更对比：线上当前版本 vs 编辑中内容</span>
          <span class="diff-stats">
            <strong class="s-add">+{{ editorDiff.added }} 新增</strong>
            <strong class="s-del">-{{ editorDiff.removed }} 删除</strong>
          </span>
        </div>
        <div class="diff-body mono">
          <div v-for="(line, idx) in editorDiff.lines" :key="idx" class="diff-row" :class="line.kind">
            <span class="d-no">{{ line.oldNo ?? '' }}</span>
            <span class="d-no">{{ line.newNo ?? '' }}</span>
            <span class="d-sign">{{ line.kind === 'add' ? '+' : line.kind === 'del' ? '-' : ' ' }}</span>
            <span class="d-txt">{{ line.text }}</span>
          </div>
        </div>
      </div>

      <div class="editor-foot-inputs">
        <el-input v-model="editor.description" :disabled="!canWrite" placeholder="配置说明（可选）" />
        <el-input v-model="editor.changeSummary" :disabled="!canWrite" placeholder="本次变更摘要（写入历史版本与安全审计）" />
      </div>

      <template #footer>
        <el-button @click="editorVisible = false">取消</el-button>
        <el-button
          v-if="canWrite"
          type="primary"
          :disabled="editor.maskPreview || syntaxStatus.level === 'error'"
          :loading="publishing"
          @click="submitPublish"
        >
          发布并实时推送
        </el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：版本历史与 LCS 行级 Diff 回滚 -->
    <el-dialog
      v-model="historyVisible"
      :title="`历史版本与行级 Diff · ${historyTarget?.dataId || ''}`"
      width="1040px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="hist-layout">
        <el-table :data="historyList" max-height="460" highlight-current-row @current-change="selectHistory">
          <el-table-column label="版本" width="70">
            <template #default="{ row }"><span class="mono" style="font-weight: 700">v{{ row.revision }}</span></template>
          </el-table-column>
          <el-table-column label="动作 / 操作人" width="135">
            <template #default="{ row }">
              <div class="cell-main">
                <span class="reg-pill mono" :class="row.opType === 'ROLLBACK' ? 'warn' : 'info'" style="width: fit-content; height: 20px; font-size: 11px">{{ row.opType }}</span>
                <span class="cell-sub">{{ row.operator }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="摘要 / 时间" min-width="150">
            <template #default="{ row }">
              <div class="cell-main">
                <span class="cell-title" style="font-size: 12.5px; font-weight: 600" :title="row.changeSummary">{{ row.changeSummary || '-' }}</span>
                <span class="cell-sub mono">{{ formatTimeStr(row.createTime) }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column v-if="canWrite" label="回滚" width="66" fixed="right" align="right">
            <template #default="{ row }">
              <el-popconfirm :title="`确认回滚至历史版本 v${row.revision}？`" @confirm="doRollback(row.revision)">
                <template #reference>
                  <el-button link type="primary">回滚</el-button>
                </template>
              </el-popconfirm>
            </template>
          </el-table-column>
        </el-table>

        <div class="diff-shell hist-diff">
          <div class="diff-head mono">
            <span>{{ selectedHist ? `当前版本 vs 历史 v${selectedHist.revision}` : '点击左侧历史行预览差异' }}</span>
            <div style="display: flex; align-items: center; gap: 10px">
              <span v-if="selectedHist" class="diff-stats">
                <strong class="s-add">+{{ historyDiff.added }}</strong>
                <strong class="s-del">-{{ historyDiff.removed }}</strong>
              </span>
              <el-switch v-model="onlyDiffLines" size="small" active-text="仅差异" inactive-text="全文" />
            </div>
          </div>
          <div class="diff-body mono">
            <div v-for="(line, idx) in visibleHistoryDiffLines" :key="idx" class="diff-row" :class="line.kind">
              <span class="d-no">{{ line.oldNo ?? '' }}</span>
              <span class="d-no">{{ line.newNo ?? '' }}</span>
              <span class="d-sign">{{ line.kind === 'add' ? '+' : line.kind === 'del' ? '-' : ' ' }}</span>
              <span class="d-txt">{{ line.text }}</span>
            </div>
            <div v-if="selectedHist && !visibleHistoryDiffLines.length" class="diff-identical">
              所选历史版本与当前线上内容完全一致，无行级差异
            </div>
          </div>
        </div>
      </div>
    </el-dialog>

    <!-- 居中模态框：跨命名空间克隆配置 -->
    <el-dialog
      v-model="cloneVisible"
      :title="`跨命名空间克隆配置（共 ${cloneTargets.length} 项）`"
      width="520px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="目标命名空间">
          <el-select v-model="cloneForm.targetNamespaceId" style="width: 100%">
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
          </el-select>
        </el-form-item>
        <el-form-item label="目标分组（留空则保持源分组不变）">
          <el-input v-model="cloneForm.targetGroupName" placeholder="留空保持原分组，如 DEFAULT_GROUP" />
        </el-form-item>
        <el-form-item label="同名冲突处理策略">
          <el-radio-group v-model="cloneForm.policy">
            <el-radio value="SKIP">跳过已存在项（安全推荐）</el-radio>
            <el-radio value="OVERWRITE">覆盖目标配置并生成新版本</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="抗量子加密策略">
          <el-radio-group v-model="cloneForm.encMode">
            <el-radio value="KEEP">继承源配置加密状态</el-radio>
            <el-radio value="FORCE_ON">全部强制开启 ML-KEM-768 加密</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <div class="clone-preview mono">
        待克隆项：{{ cloneTargets.map((i) => i.dataId).join(', ') }}
      </div>
      <template #footer>
        <el-button @click="cloneVisible = false">取消</el-button>
        <el-button type="primary" :loading="cloning" @click="submitClone">立即克隆</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：批量导入本地配置文件或 JSON 归档 -->
    <el-dialog
      v-model="importVisible"
      title="批量导入配置文件（支持 YAML / Properties / JSON 备份归档）"
      width="580px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div class="import-row">
        <el-select v-model="importNs" style="width: 180px">
          <el-option v-for="n in namespaces" :key="n.namespaceId" :label="n.namespaceName" :value="n.namespaceId" />
        </el-select>
        <el-input v-model="importGroup" placeholder="目标分组 DEFAULT_GROUP" />
      </div>
      <div style="margin-bottom: 12px">
        <el-switch v-model="importEncrypt" active-text="导入后全部启用 ML-KEM-768 抗量子加密落库" inactive-text="标准落库" />
      </div>
      <input type="file" multiple accept=".yml,.yaml,.properties,.json,.txt" class="file-picker" @change="onFilesChosen" />
      <div v-if="importQueue.length" class="import-list mono">
        已解析 {{ importQueue.length }} 项：{{ importQueue.map((i) => i.dataId).join(', ') }}
      </div>
      <template #footer>
        <el-button @click="importVisible = false">取消</el-button>
        <el-button type="primary" :loading="importing" :disabled="!importQueue.length" @click="submitBatchImport">
          批量导入并发布
        </el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：v2.0 配置灰度双轨发布 (Canary / Lane / IP / Percentage) -->
    <el-dialog
      v-model="grayVisible"
      :title="`配置灰度双轨发布 · ${grayForm.namespaceId}/${grayForm.dataId}`"
      width="740px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div v-if="grayExists" class="gray-active-banner">
        <span class="reg-pill amber mono">灰度生效中 · {{ grayForm.grayName }}</span>
        <div style="display: flex; gap: 8px">
          <el-popconfirm title="确认将当前灰度版本一键转为正式全量配置？" @confirm="doPromoteGray">
            <template #reference>
              <el-button size="small" type="success" :loading="grayWorking">一键转全量</el-button>
            </template>
          </el-popconfirm>
          <el-popconfirm title="确认中止灰度并恢复全部客户端使用正式配置？" @confirm="doStopGray">
            <template #reference>
              <el-button size="small" type="danger" plain :loading="grayWorking">中止灰度</el-button>
            </template>
          </el-popconfirm>
        </div>
      </div>

      <el-form :model="grayForm" label-position="top">
        <div style="display: grid; grid-template-columns: 1fr 1fr 1.6fr; gap: 12px">
          <el-form-item label="灰度标识 (grayName)">
            <el-input v-model="grayForm.grayName" placeholder="canary" />
          </el-form-item>
          <el-form-item label="命中策略类型">
            <el-select v-model="grayForm.grayRuleType" style="width: 100%">
              <el-option label="IP / 泳道标签 (IP_OR_LANE)" value="IP_OR_LANE" />
              <el-option label="确定性百分比 (PERCENTAGE)" value="PERCENTAGE" />
            </el-select>
          </el-form-item>
          <el-form-item label="灰度规则表达式">
            <el-input
              v-model="grayForm.grayRuleExpr"
              class="mono"
              :placeholder="grayForm.grayRuleType === 'PERCENTAGE' ? '输入 0-100，如 20' : '如 lane:canary,ip:10.0.1.8'"
            />
          </el-form-item>
        </div>
        <el-form-item label="灰度配置内容">
          <el-input v-model="grayForm.content" type="textarea" :rows="11" class="mono" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="grayVisible = false">关闭</el-button>
        <el-button type="primary" :loading="grayWorking" @click="doPublishGray">发布 / 更新灰度版本</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：v2.0 监听客户端 MD5 一致性矩阵 -->
    <el-dialog
      v-model="watchersVisible"
      :title="`实时监听客户端 MD5 一致性矩阵 · ${watchersData?.dataId || ''}`"
      width="780px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div v-if="watchersData" class="watcher-kpis">
        <span class="reg-pill info mono">服务端版本 v{{ watchersData.revision }} · MD5 {{ (watchersData.serverMd5 || '').slice(0, 12) }}</span>
        <span class="reg-pill ok mono">已同步 {{ watchersData.syncedCount }}</span>
        <span class="reg-pill" :class="watchersData.driftedCount > 0 ? 'err' : 'neutral'" style="font-family: var(--reg-font-mono)">
          漂移未同步 {{ watchersData.driftedCount }}
        </span>
      </div>
      <el-table v-loading="watchersLoading" :data="watchersData?.watchers || []" size="small" stripe>
        <el-table-column prop="serviceName" label="监听微服务" min-width="140">
          <template #default="{ row }"><span class="mono" style="font-weight: 600">{{ row.serviceName || '未注册会话' }}</span></template>
        </el-table-column>
        <el-table-column prop="clientIp" label="客户端 IP" width="130">
          <template #default="{ row }"><span class="mono">{{ row.clientIp || '-' }}</span></template>
        </el-table-column>
        <el-table-column prop="lane" label="泳道" width="90">
          <template #default="{ row }"><span class="mono">{{ row.lane || 'stable' }}</span></template>
        </el-table-column>
        <el-table-column prop="appliedMd5" label="客户端已生效 MD5" width="145">
          <template #default="{ row }"><span class="mono">{{ (row.appliedMd5 || '-').slice(0, 12) }}</span></template>
        </el-table-column>
        <el-table-column prop="syncState" label="一致性状态" width="115" align="center">
          <template #default="{ row }">
            <span class="reg-pill mono" :class="row.syncState === 'SYNCED' ? 'ok' : row.syncState === 'DRIFTED' ? 'err' : 'neutral'">
              {{ row.syncState }}
            </span>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button @click="watchersVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { CopyDocument, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  registryApi,
  type ConfigHistory,
  type ConfigItem,
  type ConfigWatchersResp,
  type NamespaceItem,
} from '../api/registry'
import { computeLcsDiff, copyText, downloadFile, formatTimeStr, validateConfigSyntax } from '../utils/diff'

const props = defineProps<{
  namespaces: NamespaceItem[]
  globalNs: string
  initialKeyword?: string
  canWrite: boolean
}>()

const emit = defineEmits<{
  (e: 'update:globalNs', v: string): void
}>()

const tableRef = ref<any>(null)
const groupFilter = ref('')
const keyword = ref(props.initialKeyword || '')
const encFilter = ref<'ALL' | 'PQC' | 'PLAIN' | 'WATCHED'>('ALL')
const loading = ref(false)
const configs = ref<ConfigItem[]>([])
const selectedRows = ref<ConfigItem[]>([])
const page = ref(1)
const pageSize = ref(20)

const editorVisible = ref(false)
const editorFullscreen = ref(false)
const editorDiffMode = ref(false)
const publishing = ref(false)
const editorOriginalContent = ref('')
const gutterRef = ref<HTMLElement | null>(null)
const textareaRef = ref<HTMLTextAreaElement | null>(null)

const editor = reactive({
  isEdit: false,
  namespaceId: 'prod',
  groupName: 'DEFAULT_GROUP',
  dataId: '',
  contentType: 'yaml',
  content: '',
  description: '',
  changeSummary: '',
  watcherCount: 0,
  maskPreview: false,
  encrypted: true,
})

const historyVisible = ref(false)
const historyTarget = ref<ConfigItem | null>(null)
const currentRawContent = ref('')
const historyList = ref<ConfigHistory[]>([])
const selectedHist = ref<ConfigHistory | null>(null)
const onlyDiffLines = ref(false)

const cloneVisible = ref(false)
const cloning = ref(false)
const cloneTargets = ref<ConfigItem[]>([])
const cloneForm = reactive({
  targetNamespaceId: 'prod',
  targetGroupName: '',
  policy: 'SKIP' as 'SKIP' | 'OVERWRITE',
  encMode: 'KEEP' as 'KEEP' | 'FORCE_ON',
})

const importVisible = ref(false)
const importNs = ref('prod')
const importGroup = ref('DEFAULT_GROUP')
const importEncrypt = ref(true)
const importing = ref(false)
const importQueue = ref<Array<{ dataId: string; content: string }>>([])

const grayVisible = ref(false)
const grayExists = ref(false)
const grayWorking = ref(false)
const grayForm = reactive({
  namespaceId: 'prod',
  groupName: 'DEFAULT_GROUP',
  dataId: '',
  grayName: 'canary',
  grayRuleType: 'IP_OR_LANE',
  grayRuleExpr: 'lane:canary',
  content: '',
  contentType: 'yaml',
  encrypted: true,
})

const watchersVisible = ref(false)
const watchersLoading = ref(false)
const watchersData = ref<ConfigWatchersResp | null>(null)

const encryptedCount = computed(() => configs.value.filter((c) => c.encrypted).length)
const watchedCount = computed(() => configs.value.filter((c) => (c.watcherCount || 0) > 0).length)
const groupOptions = computed(() => Array.from(new Set(configs.value.map((c) => c.groupName).filter(Boolean))).sort())

const filteredConfigs = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return configs.value.filter((c) => {
    if (groupFilter.value && c.groupName !== groupFilter.value) return false
    if (encFilter.value === 'PQC' && !c.encrypted) return false
    if (encFilter.value === 'PLAIN' && c.encrypted) return false
    if (encFilter.value === 'WATCHED' && !(c.watcherCount && c.watcherCount > 0)) return false
    if (kw) {
      const hay = `${c.dataId} ${c.groupName} ${c.description || ''} ${c.updateBy || ''}`.toLowerCase()
      if (!hay.includes(kw)) return false
    }
    return true
  })
})

const pagedConfigs = computed(() => {
  const start = (page.value - 1) * pageSize.value
  return filteredConfigs.value.slice(start, start + pageSize.value)
})

const editorLineCount = computed(() => Math.max(1, (editor.content || '').split(/\r?\n/).length))
const syntaxStatus = computed(() => validateConfigSyntax(editor.content, editor.contentType))
const editorDiff = computed(() => computeLcsDiff(editorOriginalContent.value, editor.content))
const historyDiff = computed(() => {
  if (!selectedHist.value) return { lines: [], added: 0, removed: 0, unchanged: 0 }
  return computeLcsDiff(selectedHist.value.content || '', currentRawContent.value)
})
const visibleHistoryDiffLines = computed(() => {
  return onlyDiffLines.value
    ? historyDiff.value.lines.filter((l) => l.kind !== 'same')
    : historyDiff.value.lines
})

function onNsChange(v: string) {
  emit('update:globalNs', v)
}

function clearSelection() {
  tableRef.value?.clearSelection?.()
  selectedRows.value = []
}

async function loadConfigs() {
  loading.value = true
  try {
    configs.value = await registryApi.listConfigs(props.globalNs, '', '', true)
    page.value = 1
  } catch (e: any) {
    ElMessage.error(e?.message || '加载配置列表失败')
  } finally {
    loading.value = false
  }
}

async function openEditor(row: ConfigItem | null) {
  editorFullscreen.value = false
  editorDiffMode.value = false
  if (!row) {
    editor.isEdit = false
    editor.namespaceId = props.globalNs || 'prod'
    editor.groupName = groupFilter.value || 'DEFAULT_GROUP'
    editor.dataId = ''
    editor.contentType = 'yaml'
    editor.content = ''
    editorOriginalContent.value = ''
    editor.description = ''
    editor.changeSummary = '新建配置'
    editor.watcherCount = 0
    editor.maskPreview = false
    editor.encrypted = true
    editorVisible.value = true
    return
  }
  editor.isEdit = true
  editor.namespaceId = row.namespaceId
  editor.groupName = row.groupName
  editor.dataId = row.dataId
  editor.contentType = row.contentType
  editor.description = row.description || ''
  editor.changeSummary = ''
  editor.maskPreview = !props.canWrite
  editorVisible.value = true
  await reloadEditorContent()
}

async function reloadEditorContent() {
  try {
    const detail = await registryApi.getConfigDetail(
      editor.namespaceId,
      editor.groupName,
      editor.dataId,
      editor.maskPreview
    )
    editor.content = detail.content || ''
    if (!editor.maskPreview) editorOriginalContent.value = detail.content || ''
    editor.watcherCount = detail.watcherCount || 0
    editor.encrypted = Boolean(detail.encrypted)
  } catch (e: any) {
    ElMessage.error(e?.message || '读取配置详情失败')
  }
}

function syncGutterScroll() {
  if (gutterRef.value && textareaRef.value) {
    gutterRef.value.scrollTop = textareaRef.value.scrollTop
  }
}

function insertTwoSpaces(e: KeyboardEvent) {
  const ta = e.target as HTMLTextAreaElement
  if (ta.readOnly) return
  const start = ta.selectionStart
  const end = ta.selectionEnd
  editor.content = editor.content.slice(0, start) + '  ' + editor.content.slice(end)
  requestAnimationFrame(() => {
    ta.selectionStart = ta.selectionEnd = start + 2
  })
}

function formatJson() {
  try {
    editor.content = JSON.stringify(JSON.parse(editor.content), null, 2)
    ElMessage.success('JSON 已格式化')
  } catch (e: any) {
    ElMessage.error(`JSON 格式化失败：${e?.message}`)
  }
}

function trimTrailingSpaces() {
  editor.content = editor.content
    .split(/\r?\n/)
    .map((l) => l.replace(/[ \t]+$/, ''))
    .join('\n')
  ElMessage.success('已清理所有行尾多余空白')
}

async function submitPublish() {
  if (!editor.dataId.trim()) {
    ElMessage.warning('请填写 Data ID')
    return
  }
  if (syntaxStatus.value.level === 'error') {
    ElMessage.error(syntaxStatus.value.message)
    return
  }
  publishing.value = true
  try {
    await registryApi.publishConfig({
      namespaceId: editor.namespaceId,
      groupName: editor.groupName || 'DEFAULT_GROUP',
      dataId: editor.dataId.trim(),
      content: editor.content,
      contentType: editor.contentType,
      description: editor.description,
      changeSummary: editor.changeSummary || '控制台发布',
      encrypted: editor.encrypted,
    })
    ElMessage.success('配置已发布并实时推送至监听客户端')
    editorVisible.value = false
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '发布配置失败')
  } finally {
    publishing.value = false
  }
}

async function onRowCommand(cmd: string, row: ConfigItem) {
  if (cmd === 'gray') {
    await openGray(row)
    return
  }
  if (cmd === 'watchers') {
    await openWatchers(row)
    return
  }
  if (cmd === 'clone') {
    openClone([row])
    return
  }
  if (cmd === 'copyKey') {
    copyText(`${row.namespaceId}/${row.groupName}/${row.dataId}`, '已复制完整配置标识')
    return
  }
  if (cmd === 'download') {
    try {
      const detail = await registryApi.getConfigDetail(row.namespaceId, row.groupName, row.dataId, !props.canWrite)
      downloadFile(row.dataId, detail.content || '', 'text/plain;charset=utf-8')
      ElMessage.success(`已下载 ${row.dataId}`)
    } catch (e: any) {
      ElMessage.error(e?.message || '下载配置失败')
    }
    return
  }
  if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm(`确认删除配置 ${row.namespaceId}/${row.dataId}？删除后将广播通知订阅客户端。`, '危险操作确认', {
        type: 'warning',
        confirmButtonText: '确认删除',
        cancelButtonText: '取消',
      })
      await registryApi.deleteConfig(row.namespaceId, row.groupName, row.dataId)
      ElMessage.success('配置已删除')
      loadConfigs()
    } catch {}
  }
}

async function openGray(row: ConfigItem) {
  grayForm.namespaceId = row.namespaceId
  grayForm.groupName = row.groupName
  grayForm.dataId = row.dataId
  grayForm.contentType = row.contentType
  grayForm.encrypted = Boolean(row.encrypted)
  grayExists.value = false
  try {
    const existing = await registryApi.getConfigGray(row.namespaceId, row.groupName, row.dataId)
    if (existing) {
      grayExists.value = true
      grayForm.grayName = existing.grayName || 'canary'
      grayForm.grayRuleType = existing.grayRuleType || 'IP_OR_LANE'
      grayForm.grayRuleExpr = existing.grayRuleExpr || ''
      grayForm.content = existing.content || ''
    } else {
      const detail = await registryApi.getConfigDetail(row.namespaceId, row.groupName, row.dataId, false)
      grayForm.grayName = 'canary'
      grayForm.grayRuleType = 'IP_OR_LANE'
      grayForm.grayRuleExpr = 'lane:canary'
      grayForm.content = detail.content || ''
    }
    grayVisible.value = true
  } catch (e: any) {
    ElMessage.error(e?.message || '加载配置灰度信息失败')
  }
}

async function doPublishGray() {
  if (!grayForm.grayRuleExpr.trim()) {
    ElMessage.warning('请填写灰度命中规则表达式（如 lane:canary 或百分比 20）')
    return
  }
  grayWorking.value = true
  try {
    await registryApi.publishConfigGray({ ...grayForm })
    ElMessage.success('配置灰度版本已发布并实时广播')
    grayExists.value = true
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '发布配置灰度失败')
  } finally {
    grayWorking.value = false
  }
}

async function doPromoteGray() {
  grayWorking.value = true
  try {
    await registryApi.promoteConfigGray(grayForm.namespaceId, grayForm.groupName, grayForm.dataId)
    ElMessage.success('灰度版本已一键转为正式全量配置')
    grayVisible.value = false
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '转全量失败')
  } finally {
    grayWorking.value = false
  }
}

async function doStopGray() {
  grayWorking.value = true
  try {
    await registryApi.stopConfigGray(grayForm.namespaceId, grayForm.groupName, grayForm.dataId)
    ElMessage.success('已中止配置灰度')
    grayVisible.value = false
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '中止灰度失败')
  } finally {
    grayWorking.value = false
  }
}

async function openWatchers(row: ConfigItem) {
  watchersVisible.value = true
  watchersLoading.value = true
  watchersData.value = null
  try {
    watchersData.value = await registryApi.listConfigWatchers(row.namespaceId, row.groupName, row.dataId)
  } catch (e: any) {
    ElMessage.error(e?.message || '查询监听客户端一致性失败')
  } finally {
    watchersLoading.value = false
  }
}

function openClone(rows: ConfigItem[]) {
  cloneTargets.value = [...rows]
  cloneForm.targetNamespaceId = props.namespaces[0]?.namespaceId || 'prod'
  cloneForm.targetGroupName = ''
  cloneForm.policy = 'SKIP'
  cloneForm.encMode = 'KEEP'
  cloneVisible.value = true
}

async function submitClone() {
  if (!cloneTargets.value.length) return
  cloning.value = true
  try {
    const res = await registryApi.cloneConfigs({
      targetNamespaceId: cloneForm.targetNamespaceId,
      targetGroupName: cloneForm.targetGroupName.trim() || undefined,
      policy: cloneForm.policy,
      encrypted: cloneForm.encMode === 'FORCE_ON' ? true : null,
      items: cloneTargets.value.map((r) => ({
        namespaceId: r.namespaceId,
        groupName: r.groupName,
        dataId: r.dataId,
      })),
    })
    ElMessage.success(`克隆完成：成功 ${res.cloned} 项，跳过 ${res.skipped} 项`)
    cloneVisible.value = false
    clearSelection()
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '克隆配置失败')
  } finally {
    cloning.value = false
  }
}

async function doBatchDelete() {
  if (!selectedRows.value.length) return
  try {
    const res = await registryApi.batchDeleteConfigs(
      selectedRows.value.map((r) => ({ namespaceId: r.namespaceId, groupName: r.groupName, dataId: r.dataId }))
    )
    ElMessage.success(`已批量删除 ${res.deleted} 项配置`)
    clearSelection()
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '批量删除失败')
  }
}

async function exportConfigs(list: ConfigItem[]) {
  if (!list.length) {
    ElMessage.warning('没有可导出的配置')
    return
  }
  const bundle: Array<Record<string, any>> = []
  for (const r of list) {
    try {
      const d = await registryApi.getConfigDetail(r.namespaceId, r.groupName, r.dataId, !props.canWrite)
      bundle.push({
        namespaceId: d.namespaceId,
        groupName: d.groupName,
        dataId: d.dataId,
        contentType: d.contentType,
        encrypted: d.encrypted,
        description: d.description,
        content: d.content,
      })
    } catch {}
  }
  downloadFile(
    `dwl-registry-configs-${props.globalNs || 'all'}-${new Date().toISOString().slice(0, 10)}.json`,
    JSON.stringify({ exportedAt: new Date().toISOString(), count: bundle.length, items: bundle }, null, 2)
  )
  ElMessage.success(`已导出 ${bundle.length} 项配置归档`)
}

async function openHistory(row: ConfigItem) {
  historyTarget.value = row
  selectedHist.value = null
  onlyDiffLines.value = false
  historyVisible.value = true
  try {
    const [detail, hist] = await Promise.all([
      registryApi.getConfigDetail(row.namespaceId, row.groupName, row.dataId, !props.canWrite),
      registryApi.listConfigHistory(row.namespaceId, row.groupName, row.dataId),
    ])
    currentRawContent.value = detail.content || ''
    historyList.value = hist
    if (hist.length > 0) selectedHist.value = hist[0]
  } catch (e: any) {
    ElMessage.error(e?.message || '读取历史版本失败')
  }
}

function selectHistory(row: ConfigHistory | null) {
  selectedHist.value = row
}

async function doRollback(targetRevision: number) {
  if (!historyTarget.value) return
  try {
    await registryApi.rollbackConfig({
      namespaceId: historyTarget.value.namespaceId,
      groupName: historyTarget.value.groupName,
      dataId: historyTarget.value.dataId,
      targetRevision,
    })
    ElMessage.success(`已回滚至历史版本 v${targetRevision}`)
    historyVisible.value = false
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '回滚失败')
  }
}

async function onFilesChosen(ev: Event) {
  const files = (ev.target as HTMLInputElement).files
  if (!files) return
  const list: Array<{ dataId: string; content: string }> = []
  for (const f of Array.from(files)) {
    const text = await f.text()
    if (f.name.endsWith('.json')) {
      try {
        const parsed = JSON.parse(text)
        if (parsed && Array.isArray(parsed.items)) {
          for (const it of parsed.items) {
            if (it?.dataId) list.push({ dataId: String(it.dataId), content: String(it.content ?? '') })
          }
          continue
        }
      } catch {}
    }
    list.push({ dataId: f.name, content: text })
  }
  importQueue.value = list
}

async function submitBatchImport() {
  importing.value = true
  try {
    const res = await registryApi.batchImportConfigs(
      importQueue.value.map((f) => ({
        namespaceId: importNs.value,
        groupName: importGroup.value || 'DEFAULT_GROUP',
        dataId: f.dataId,
        content: f.content,
        encrypted: importEncrypt.value,
      }))
    )
    ElMessage.success(`已批量导入并发布 ${res.imported} 项配置`)
    importQueue.value = []
    importVisible.value = false
    loadConfigs()
  } catch (e: any) {
    ElMessage.error(e?.message || '批量导入失败')
  } finally {
    importing.value = false
  }
}

watch(() => props.globalNs, loadConfigs)
watch(() => props.initialKeyword, (v) => {
  if (v !== undefined) keyword.value = v
})

onMounted(loadConfigs)
defineExpose({ reload: loadConfigs })
</script>

<style scoped lang="scss">
.store-badges {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.fmt-tag {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 6px;
  border-radius: 5px;
  background: var(--reg-sunken);
  color: var(--reg-ink-mute);
  text-transform: uppercase;
}

.editor-grid {
  display: grid;
  grid-template-columns: 160px 160px 1fr 120px;
  gap: 10px;
  margin-bottom: 10px;
}

.editor-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  .et-left,
  .et-right {
    display: flex;
    align-items: center;
    gap: 6px;
    flex-wrap: wrap;
  }
}

.editor-switches {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  margin-bottom: 10px;
  border-radius: 10px;
  background: var(--reg-sunken);
}

.code-shell {
  display: flex;
  height: 360px;
  border: 1px solid var(--reg-line-ctl);
  border-radius: 12px;
  overflow: hidden;
  background: #f8fafd;
  &.tall { height: 56vh; }
}

.line-gutter {
  width: 48px;
  flex-shrink: 0;
  padding: 10px 6px 10px 0;
  background: #eef3fa;
  border-right: 1px solid var(--reg-line);
  color: #8b97aa;
  font-size: 12px;
  line-height: 1.55;
  text-align: right;
  overflow: hidden;
  user-select: none;
  .ln { padding-right: 4px; }
}

.code-textarea {
  flex: 1;
  border: 0;
  outline: none;
  resize: none;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.55;
  background: #ffffff;
  color: var(--reg-ink);
  white-space: pre;
  overflow: auto;
}

.watcher-btn {
  border: 0;
  cursor: pointer;
}

.gray-active-banner {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--reg-amber-bg);
  margin-bottom: 12px;
}

.watcher-kpis {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 12px;
}

.diff-shell {
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  height: 360px;
  &.tall { height: 56vh; }
  &.hist-diff { height: 460px; }
}

.diff-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 12px;
  font-size: 12px;
  background: var(--reg-sunken);
  border-bottom: 1px solid var(--reg-line);
  color: var(--reg-ink-body);
}

.diff-stats {
  display: inline-flex;
  gap: 8px;
  .s-add { color: #006e37; }
  .s-del { color: #a81b29; }
}

.diff-body {
  flex: 1;
  overflow: auto;
  font-size: 12px;
  line-height: 1.55;
  background: #ffffff;
}

.diff-row {
  display: grid;
  grid-template-columns: 38px 38px 18px 1fr;
  padding: 0 8px;
  white-space: pre;
  .d-no {
    color: #94a3b8;
    text-align: right;
    padding-right: 6px;
    user-select: none;
  }
  .d-sign { font-weight: 700; text-align: center; user-select: none; }
  &.add { background: #e8f8ef; color: #065f46; }
  &.del { background: #feecef; color: #991b1b; }
  &.same { color: var(--reg-ink-mute); }
}

.diff-identical {
  padding: 40px 20px;
  text-align: center;
  color: var(--reg-ink-mute);
}

.editor-foot-inputs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-top: 12px;
}

.hist-layout {
  display: grid;
  grid-template-columns: 440px 1fr;
  gap: 14px;
}

.clone-preview {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--reg-sunken);
  font-size: 12px;
  color: var(--reg-ink-body);
  max-height: 90px;
  overflow-y: auto;
}

.import-row {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}

.file-picker {
  width: 100%;
  padding: 16px;
  border: 1px dashed var(--reg-line-ctl);
  border-radius: 12px;
  background: var(--reg-sunken);
}

.import-list {
  margin-top: 12px;
  font-size: 12px;
  color: var(--reg-ink-body);
  max-height: 110px;
  overflow-y: auto;
}
</style>
