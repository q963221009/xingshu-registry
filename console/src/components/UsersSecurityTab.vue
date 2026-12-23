<template>
  <div class="sec-wrap">
    <!-- 顶部子页签切换条，彻底解决单页堆砌过长 -->
    <div class="subtab-bar">
      <el-segmented v-model="subTab" :options="subTabOptions" />
      <div class="subtab-kpis" v-if="sec">
        <span class="reg-pill" :class="sec.pqcMode === 'STRICT_PQC_ONLY' ? 'ok' : 'info'">
          <i class="dot pulse" />{{ sec.pqcMode === 'STRICT_PQC_ONLY' ? '严格单轨 PQC' : '双轨 PQC' }}
        </span>
        <span class="reg-pill violet mono">密文配置 {{ sec.encryptedConfigCount }}</span>
        <span class="reg-pill info mono" v-if="sec.integratedAppCount !== undefined">集成应用 {{ sec.integratedAppCount }}</span>
        <span class="reg-pill" :class="sec.highRiskAudit24h > 0 ? 'warn' : 'ok'">
          <i class="dot" />24h 高危 {{ sec.highRiskAudit24h }}
        </span>
      </div>
    </div>

    <!-- 子页签 1：安全态势总览 -->
    <div v-if="subTab === 'posture'" class="reg-card stagger-in" v-loading="loadingSec">
      <div class="section-head">
        <div class="title-group">
          <div class="reg-tile violet"><el-icon><Lock /></el-icon></div>
          <div>
            <h3>抗量子与零信任安全架构态势</h3>
            <span class="hint mono">{{ sec?.pqcAlgorithm }} · 信封前缀 {{ sec?.envelopePrefix }}</span>
          </div>
        </div>
        <el-button size="small" @click="loadSecurity">刷新态势</el-button>
      </div>

      <div v-if="sec" class="policy-grid">
        <div class="policy-item">
          <span class="k">传输层后量子隧道</span>
          <span class="v">{{ sec.pqcTransportTunnel || 'pqc-v1 双向密文' }}</span>
          <span class="sub mono">入站解密 {{ sec.encryptedReqCount ?? 0 }} · 出站加密 {{ sec.encryptedRespCount ?? 0 }}</span>
        </div>
        <div class="policy-item">
          <span class="k">后量子密钥标识 (KID)</span>
          <span class="v mono">KEM: {{ sec.kemKid || '-' }}</span>
          <span class="sub mono">DSA: {{ sec.dsaKid || '-' }}</span>
        </div>
        <div class="policy-item">
          <span class="k">WAF 安全护盾</span>
          <span class="v">{{ sec.wafShield || 'SQLi/XSS/路径穿越实时阻断' }}</span>
          <span class="sub">全量管理面与数据面路径实时巡检</span>
        </div>
        <div class="policy-item">
          <span class="k">口令哈希与防爆破策略</span>
          <span class="v">{{ sec.passwordHash }}</span>
          <span class="sub">{{ sec.bruteForcePolicy }}</span>
        </div>
        <div class="policy-item">
          <span class="k">首登强改密与会话吊销</span>
          <span class="v">{{ sec.pwdResetGuard }}</span>
          <span class="sub">{{ sec.tokenRevocation }}</span>
        </div>
        <div class="policy-item">
          <span class="k">数据面网络物理隔离</span>
          <span class="v">{{ sec.dataPlaneIsolation }}</span>
          <span class="sub">Nginx 公网 403 阻断 /v1/data/**</span>
        </div>
      </div>
    </div>

    <!-- 子页签 2：用户与 RBAC 权限管理 -->
    <div v-if="subTab === 'users' && isSuperAdmin" class="reg-card stagger-in">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-input v-model="userKeyword" placeholder="搜索账号或姓名..." clearable style="width: 220px">
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <el-select v-model="userRoleFilter" style="width: 145px">
            <el-option label="全部角色" value="" />
            <el-option label="超级管理员" value="SUPER_ADMIN" />
            <el-option label="运维操作员" value="OPERATOR" />
            <el-option label="只读观察者" value="VIEWER" />
          </el-select>
        </div>
        <div class="toolbar-actions">
          <el-button @click="loadUsers">刷新用户</el-button>
          <el-button type="primary" @click="openCreateUser">新增控制台用户</el-button>
        </div>
      </div>

      <el-table v-loading="loadingUsers" :data="filteredUsers" stripe>
        <el-table-column label="账号 / 姓名" min-width="190">
          <template #default="{ row }">
            <div class="cell-main">
              <div class="cell-title-row">
                <span class="cell-title mono">{{ row.username }}</span>
                <span v-if="row.username === currentUsername" class="reg-pill info" style="height: 19px; font-size: 10.5px">当前</span>
              </div>
              <span class="cell-sub">{{ row.displayName || '-' }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="角色权限" width="130">
          <template #default="{ row }">
            <span class="reg-pill" :class="roleClass(row.roleCode)">{{ roleLabel(row.roleCode) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="命名空间作用域" min-width="155">
          <template #default="{ row }">
            <span class="reg-pill neutral mono">
              {{ row.allowedNamespaces === '*' ? '全部空间 (*)' : row.allowedNamespaces }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="账号状态" width="150">
          <template #default="{ row }">
            <div style="display: flex; align-items: center; gap: 5px">
              <span class="reg-pill" :class="row.status === 1 ? 'ok' : 'err'">
                <i class="dot" />{{ row.status === 1 ? '正常' : '已停用' }}
              </span>
              <span v-if="row.pwdResetRequired" class="reg-pill warn" style="height: 21px; font-size: 11px">待改密</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="最近登录 / 会话版本" width="190">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="mono" style="font-size: 12.5px; color: var(--reg-ink-body)">{{ row.lastLoginIp || '-' }} · tv{{ row.tokenVersion }}</span>
              <span class="cell-sub mono">{{ formatTimeStr(row.lastLoginAt) }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="150" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" @click="openEditUser(row)">编辑</el-button>
              <el-dropdown trigger="click" @command="(c: string) => onUserRowCmd(c, row)">
                <el-button link type="primary">更多</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="resetPwd">重置密码</el-dropdown-item>
                    <el-dropdown-item command="revoke">强制踢下线</el-dropdown-item>
                    <el-dropdown-item
                      v-if="row.username !== currentUsername"
                      command="delete"
                      divided
                      style="color: #be2132"
                    >
                      永久删除用户
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 子页签 3：应用集成授权（仅 SUPER_ADMIN） -->
    <div v-if="subTab === 'integrations' && isSuperAdmin" class="reg-card stagger-in">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <span class="hint" style="font-size: 12.5px; color: var(--reg-ink-mute)">
            管理接入星枢控制平面的受信任应用（AppKey / HMAC-SHA256 签名 / 联邦免密 SSO 票据签发），密钥经 ML-KEM-768 加密落库
          </span>
        </div>
        <div class="toolbar-actions">
          <el-button @click="loadIntegrations">刷新应用</el-button>
          <el-button type="primary" @click="openCreateIntegration">新增应用集成</el-button>
        </div>
      </div>

      <el-table v-loading="loadingInt" :data="integrations" stripe>
        <el-table-column label="集成应用 / AppKey" min-width="230">
          <template #default="{ row }">
            <div class="cell-main">
              <div class="cell-title-row">
                <span class="cell-title">{{ row.appName }}</span>
                <button class="copy-mini" title="复制 AppKey" @click.stop="copyText(row.appKey, '已复制 AppKey')">
                  <el-icon size="13"><CopyDocument /></el-icon>
                </button>
              </div>
              <span class="cell-sub mono">{{ row.appKey }} · {{ row.secretPrefix }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="允许签发角色" width="210">
          <template #default="{ row }">
            <div style="display: flex; gap: 4px; flex-wrap: wrap">
              <span
                v-for="r in (row.allowedRoles || '').split(',').filter(Boolean)"
                :key="r"
                class="reg-pill"
                :class="roleClass(r.trim())"
                style="height: 21px; font-size: 11px"
              >
                {{ roleLabel(r.trim()) }}
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="空间 / 来源白名单" min-width="200">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="mono" style="font-size: 12px; color: var(--reg-ink-body)">空间: {{ row.allowedNamespaces || '*' }}</span>
              <span class="cell-sub mono" :title="row.allowedOrigins">{{ row.allowedOrigins || '-' }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="双向网关授权" min-width="210">
          <template #default="{ row }">
            <div class="cell-main">
              <span
                class="reg-pill"
                :class="row.bidirectionalEnabled ? (row.gatewayKeyConfigured ? 'ok' : 'warn') : 'neutral'"
                style="width: fit-content; height: 21px; font-size: 11px"
              >
                <i class="dot" />
                {{ row.bidirectionalEnabled ? (row.gatewayKeyConfigured ? `双向已绑定 · ${row.gatewayAppId}` : '双向待填网关 AppKey') : '单向免密' }}
              </span>
              <span v-if="row.bidirectionalEnabled" class="cell-sub mono" :title="`${row.gatewayBaseUrl}${row.gatewayRoutePrefix}`">
                {{ row.gatewayRoutePrefix || '/admin-api/registry-ops' }} · {{ row.gatewayKeyPrefix || '未配置' }}
              </span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="调用 / 最近使用" width="150" align="right">
          <template #default="{ row }">
            <div class="cell-main" style="align-items: flex-end">
              <span class="mono" style="font-weight: 700; font-size: 13px">{{ row.callCount || 0 }} 次</span>
              <span class="cell-sub mono">{{ formatTimeStr(row.lastUsedAt) }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-switch
              :model-value="row.status === 1"
              inline-prompt
              active-text="启用"
              inactive-text="停用"
              @change="(v: any) => toggleIntegrationStatus(row, Boolean(v))"
            />
          </template>
        </el-table-column>

        <el-table-column label="操作" width="210" fixed="right" align="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button
                v-if="row.bidirectionalEnabled"
                link
                type="success"
                :loading="testingGwId === row.id"
                @click="testGateway(row)"
              >
                测双向
              </el-button>
              <el-button link type="primary" @click="openEditIntegration(row)">编辑</el-button>
              <el-dropdown trigger="click" @command="(c: string) => onIntRowCmd(c, row)">
                <el-button link type="primary">更多</el-button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="rotate">轮换集成密钥</el-dropdown-item>
                    <el-dropdown-item command="copyKey">复制 AppKey</el-dropdown-item>
                    <el-dropdown-item
                      v-if="row.appKey !== 'dwl_ops_platform'"
                      command="delete"
                      divided
                      style="color: #be2132"
                    >
                      删除集成应用
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- 子页签 4：全量安全操作审计日志 -->
    <div v-if="subTab === 'audit'" class="reg-card stagger-in">
      <div class="list-toolbar">
        <div class="toolbar-filters">
          <el-select v-model="auditCat" style="width: 130px" @change="loadAudit">
            <el-option label="全部分类" value="" />
            <el-option label="认证鉴权" value="AUTH" />
            <el-option label="用户权限" value="USER" />
            <el-option label="后端服务" value="SERVICE" />
            <el-option label="配置中心" value="CONFIG" />
            <el-option label="前端应用" value="FRONTEND" />
          </el-select>
          <el-select v-model="auditRisk" style="width: 125px" @change="loadAudit">
            <el-option label="全部风险" value="" />
            <el-option label="高危 HIGH" value="HIGH" />
            <el-option label="中危 MEDIUM" value="MEDIUM" />
            <el-option label="常规 LOW" value="LOW" />
          </el-select>
          <el-input
            v-model="auditKeyword"
            placeholder="搜索操作人、动作、目标或详情..."
            clearable
            style="width: 240px"
            @input="auditPage = 1"
          >
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
        </div>
        <div class="toolbar-actions">
          <el-button @click="exportAuditCsv">导出 CSV</el-button>
          <el-button type="primary" :loading="loadingAudit" @click="loadAudit">刷新日志</el-button>
        </div>
      </div>

      <el-table v-loading="loadingAudit" :data="pagedAudits" stripe @row-click="openAuditDetail" style="cursor: pointer">
        <el-table-column label="时间" width="168">
          <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ formatTimeStr(row.createTime) }}</span></template>
        </el-table-column>
        <el-table-column label="操作人 / 来源 IP" width="170">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="cell-title mono" style="font-size: 13px">{{ row.operator || '-' }}</span>
              <span class="cell-sub mono">{{ row.clientIp || '-' }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="分类 / 动作" width="210">
          <template #default="{ row }">
            <div class="cell-main">
              <span class="mono" style="font-weight: 700; font-size: 12.5px">{{ row.action }}</span>
              <span class="cell-sub mono">{{ row.category }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="风险" width="92" align="center">
          <template #default="{ row }">
            <span class="reg-pill" :class="row.riskLevel === 'HIGH' ? 'err' : row.riskLevel === 'MEDIUM' ? 'warn' : 'ok'">
              <i class="dot" />{{ row.riskLevel }}
            </span>
          </template>
        </el-table-column>
        <el-table-column prop="target" label="目标对象" min-width="175" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono" style="font-size: 12.5px">{{ row.target }}</span></template>
        </el-table-column>
        <el-table-column prop="detail" label="审计详情" min-width="200" show-overflow-tooltip />
        <el-table-column label="查看" width="70" align="right" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click.stop="openAuditDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="table-footer">
        <span class="footer-meta mono">共 {{ filteredAudits.length }} 条记录 · 点击任意行查看完整审计详情</span>
        <el-pagination
          v-model:current-page="auditPage"
          v-model:page-size="auditPageSize"
          :total="filteredAudits.length"
          :page-sizes="[15, 30, 50, 100]"
          layout="sizes, prev, pager, next"
          size="small"
          background
        />
      </div>
    </div>

    <!-- 居中模态框：新增/编辑用户（可视化多选命名空间 + 密码强度条 + 随机强密码生成） -->
    <el-dialog
      v-model="userDialogVisible"
      :title="userForm.id ? `编辑用户权限 · ${userForm.username}` : '新增控制台用户'"
      width="520px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="userForm" label-position="top">
        <div class="form-grid-2">
          <el-form-item label="登录账号">
            <el-input v-model="userForm.username" :disabled="Boolean(userForm.id)" placeholder="如 ops_li" />
          </el-form-item>
          <el-form-item label="显示名称">
            <el-input v-model="userForm.displayName" placeholder="如 李运维" />
          </el-form-item>
        </div>

        <el-form-item v-if="!userForm.id" label="初始密码">
          <div style="display: flex; gap: 8px; width: 100%">
            <el-input v-model="userForm.password" type="password" show-password placeholder="≥8位含至少3类字符" />
            <el-button @click="genCreatePwd">随机生成</el-button>
          </div>
          <div class="pwd-meter">
            <div class="pwd-bar"><div class="pwd-fill" :style="{ width: createPwdScore.score + '%', background: createPwdScore.color }" /></div>
            <span :style="{ color: createPwdScore.color }">{{ createPwdScore.label }}</span>
          </div>
        </el-form-item>

        <el-form-item label="角色权限">
          <el-select v-model="userForm.roleCode" style="width: 100%">
            <el-option label="超级管理员 (SUPER_ADMIN · 全量权限)" value="SUPER_ADMIN" />
            <el-option label="运维操作员 (OPERATOR · 服务/配置/前端治理)" value="OPERATOR" />
            <el-option label="只读观察者 (VIEWER · 只读与脱敏查看)" value="VIEWER" />
          </el-select>
        </el-form-item>

        <el-form-item label="允许操作的命名空间">
          <el-select v-model="userForm.nsList" multiple style="width: 100%" placeholder="选择命名空间（选 * 表示全部）" @change="normalizeNsSelection">
            <el-option label="全部命名空间 (*)" value="*" />
            <el-option v-for="n in namespaces" :key="n.namespaceId" :label="`${n.namespaceName} (${n.namespaceId})`" :value="n.namespaceId" />
          </el-select>
        </el-form-item>

        <el-form-item v-if="!userForm.id" label="首次登录强制改密">
          <el-switch v-model="userForm.pwdResetRequired" active-text="开启（推荐）" inactive-text="关闭" />
        </el-form-item>
        <el-form-item v-else label="账号状态">
          <el-switch v-model="userForm.enabledBool" active-text="正常启用" inactive-text="停用并踢下线" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="userDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingUser" @click="submitUser">保存用户配置</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：重置密码 -->
    <el-dialog
      v-model="resetVisible"
      :title="`重置密码 · ${resetTarget?.username || ''}`"
      width="460px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form label-position="top">
        <el-form-item label="新密码">
          <div style="display: flex; gap: 8px; width: 100%">
            <el-input v-model="resetPwd" type="password" show-password placeholder="输入新密码或点击随机生成" />
            <el-button @click="genResetPwd">随机生成</el-button>
          </div>
          <div class="pwd-meter">
            <div class="pwd-bar"><div class="pwd-fill" :style="{ width: resetPwdScore.score + '%', background: resetPwdScore.color }" /></div>
            <span :style="{ color: resetPwdScore.color }">{{ resetPwdScore.label }}</span>
          </div>
        </el-form-item>
        <el-form-item label="下次登录强制用户修改密码">
          <el-switch v-model="resetForce" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="resetVisible = false">取消</el-button>
        <el-button type="primary" :loading="resetting" @click="submitResetPwd">确认重置并踢旧会话</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：新增/编辑集成应用 -->
    <el-dialog
      v-model="intDialogVisible"
      :title="intForm.id ? `编辑集成应用 · ${intForm.appKey}` : '新增应用集成授权'"
      width="540px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-form :model="intForm" label-position="top">
        <div class="form-grid-2">
          <el-form-item label="应用标识 (AppKey，留空自动生成)">
            <el-input v-model="intForm.appKey" :disabled="Boolean(intForm.id)" placeholder="例如 dwl_ci_runner" />
          </el-form-item>
          <el-form-item label="应用名称">
            <el-input v-model="intForm.appName" placeholder="例如 持续交付流水线" />
          </el-form-item>
        </div>
        <el-form-item label="允许联邦签发的角色上限">
          <el-checkbox-group v-model="intForm.rolesList">
            <el-checkbox value="SUPER_ADMIN">超级管理员</el-checkbox>
            <el-checkbox value="OPERATOR">运维操作员</el-checkbox>
            <el-checkbox value="VIEWER">只读观察者</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="允许访问命名空间（* 表示全部）">
          <el-input v-model="intForm.allowedNamespaces" placeholder="* 或 prod,dev" />
        </el-form-item>
        <el-form-item label="允许内嵌/回调域名白名单">
          <el-input v-model="intForm.allowedOrigins" placeholder="https://admin.example.com" />
        </el-form-item>

        <el-divider content-position="left">双向网关授权配置（仅平台集成页生效，独立访问不受影响）</el-divider>
        <el-form-item label="开启双向授权（集成页全流量经业务网关 dwl-gateway）">
          <el-switch v-model="intForm.bidirectionalEnabled" active-text="开启双向校验" inactive-text="关闭" />
        </el-form-item>
        <template v-if="intForm.bidirectionalEnabled">
          <div class="form-grid-2">
            <el-form-item label="平台网关地址">
              <el-input v-model="intForm.gatewayBaseUrl" placeholder="https://api.example.com" />
            </el-form-item>
            <el-form-item label="网关路由前缀">
              <el-input v-model="intForm.gatewayRoutePrefix" placeholder="/admin-api/registry-ops" />
            </el-form-item>
            <el-form-item label="平台网关应用 ID (AppId)">
              <el-input v-model="intForm.gatewayAppId" placeholder="对应网关应用管理的 dwl-registry-ops" />
            </el-form-item>
            <el-form-item label="平台网关应用密钥 (AppKey)">
              <el-input
                v-model="intForm.gatewayAppKey"
                type="password"
                show-password
                :placeholder="intForm.gatewayKeyConfigured ? '已加密存储，留空保持不变' : '填入网关应用管理生成的 AppKey'"
              />
            </el-form-item>
          </div>
        </template>

        <el-form-item label="备注说明">
          <el-input v-model="intForm.remark" type="textarea" :rows="2" placeholder="可选说明" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="intDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingInt" @click="submitIntegration">保存集成应用</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：一次性展示应用集成明文密钥 -->
    <el-dialog
      v-model="secretRevealVisible"
      title="应用集成凭证（仅展示一次，请立即妥善保存）"
      width="560px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="服务端已使用 NIST ML-KEM-768 加密落库，关闭本窗口后不再回显明文 AppSecret。"
        style="margin-bottom: 14px"
      />
      <div class="audit-detail-box">
        <div class="ad-row"><span class="k">应用名称</span><span class="v">{{ revealedAppName }}</span></div>
        <div class="ad-row"><span class="k">AppKey</span><span class="v mono">{{ revealedAppKey }}</span></div>
        <div class="ad-row"><span class="k">AppSecret</span><span class="v mono" style="color: #2b45c5">{{ revealedSecret }}</span></div>
        <div class="ad-row"><span class="k">签名算法</span><span class="v mono">HMAC-SHA256 + Timestamp(±5m) + Nonce</span></div>
      </div>
      <template #footer>
        <el-button @click="copyText(`AppKey: ${revealedAppKey}\nAppSecret: ${revealedSecret}`, '已复制集成凭证')">一键复制凭证</el-button>
        <el-button type="primary" @click="secretRevealVisible = false">我已保存</el-button>
      </template>
    </el-dialog>

    <!-- 居中模态框：安全审计详情 -->
    <el-dialog
      v-model="auditDetailVisible"
      :title="`安全审计详情 #${activeAudit?.id || ''}`"
      width="620px"
      align-center
      append-to-body
      destroy-on-close
      class="dwl-center-dialog"
    >
      <div v-if="activeAudit" class="audit-detail-box">
        <div class="ad-row"><span class="k">发生时间</span><span class="v mono">{{ formatTimeStr(activeAudit.createTime) }}</span></div>
        <div class="ad-row"><span class="k">操作人 / 角色</span><span class="v mono">{{ activeAudit.operator || '-' }} ({{ activeAudit.roleCode || '-' }})</span></div>
        <div class="ad-row"><span class="k">来源 IP</span><span class="v mono">{{ activeAudit.clientIp || '-' }}</span></div>
        <div class="ad-row"><span class="k">分类 / 动作</span><span class="v mono">{{ activeAudit.category }} · {{ activeAudit.action }}</span></div>
        <div class="ad-row">
          <span class="k">风险等级 / 结果</span>
          <span class="v">
            <span class="reg-pill" :class="activeAudit.riskLevel === 'HIGH' ? 'err' : activeAudit.riskLevel === 'MEDIUM' ? 'warn' : 'ok'">
              <i class="dot" />{{ activeAudit.riskLevel }}
            </span>
            <span class="reg-pill info mono" style="margin-left: 6px">{{ activeAudit.result || 'SUCCESS' }}</span>
          </span>
        </div>
        <div class="ad-row"><span class="k">目标对象</span><span class="v mono">{{ activeAudit.target || '-' }}</span></div>
        <div class="ad-detail-block">
          <div class="ad-lbl">完整操作详情</div>
          <pre class="ad-pre mono">{{ activeAudit.detail || '-' }}</pre>
        </div>
      </div>
      <template #footer>
        <el-button @click="activeAudit && copyText(JSON.stringify(activeAudit, null, 2), '已复制审计 JSON')">复制 JSON</el-button>
        <el-button type="primary" @click="auditDetailVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { CopyDocument, Lock, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  registryApi,
  type AuditLogItem,
  type IntegratedAppItem,
  type NamespaceItem,
  type RegistryUserItem,
  type SecuritySummary,
} from '../api/registry'
import { copyText, downloadCsv, formatTimeStr, generateStrongPassword, scorePassword } from '../utils/diff'

const props = defineProps<{
  namespaces: NamespaceItem[]
  isSuperAdmin: boolean
  currentUsername: string
}>()

const subTab = ref<'posture' | 'users' | 'integrations' | 'audit'>(props.isSuperAdmin ? 'integrations' : 'posture')
const subTabOptions = computed(() => {
  const opts = [{ label: '安全态势总览', value: 'posture' }]
  if (props.isSuperAdmin) {
    opts.push({ label: '应用集成授权', value: 'integrations' })
    opts.push({ label: '用户与 RBAC 权限', value: 'users' })
  }
  opts.push({ label: '全量安全审计日志', value: 'audit' })
  return opts
})

const integrations = ref<IntegratedAppItem[]>([])
const loadingInt = ref(false)
const testingGwId = ref(0)
const intDialogVisible = ref(false)
const savingInt = ref(false)
const intForm = reactive({
  id: 0,
  appKey: '',
  appName: '',
  rolesList: ['OPERATOR', 'VIEWER'] as string[],
  allowedNamespaces: '*',
  allowedOrigins: 'https://admin.example.com',
  remark: '',
  bidirectionalEnabled: true,
  gatewayBaseUrl: 'https://api.example.com',
  gatewayRoutePrefix: '/admin-api/registry-ops',
  gatewayAppId: 'dwl-registry-ops',
  gatewayAppKey: '',
  gatewayKeyConfigured: false,
})
const secretRevealVisible = ref(false)
const revealedAppName = ref('')
const revealedAppKey = ref('')
const revealedSecret = ref('')

const sec = ref<SecuritySummary | null>(null)
const loadingSec = ref(false)

const users = ref<RegistryUserItem[]>([])
const loadingUsers = ref(false)
const userKeyword = ref('')
const userRoleFilter = ref('')

const audits = ref<AuditLogItem[]>([])
const loadingAudit = ref(false)
const auditCat = ref('')
const auditRisk = ref('')
const auditKeyword = ref('')
const auditPage = ref(1)
const auditPageSize = ref(15)
const auditDetailVisible = ref(false)
const activeAudit = ref<AuditLogItem | null>(null)

const userDialogVisible = ref(false)
const savingUser = ref(false)
const userForm = reactive({
  id: 0,
  username: '',
  displayName: '',
  password: '',
  roleCode: 'OPERATOR',
  nsList: ['*'] as string[],
  pwdResetRequired: true,
  enabledBool: true,
})

const resetVisible = ref(false)
const resetTarget = ref<RegistryUserItem | null>(null)
const resetPwd = ref('')
const resetForce = ref(true)
const resetting = ref(false)

const createPwdScore = computed(() => scorePassword(userForm.password))
const resetPwdScore = computed(() => scorePassword(resetPwd.value))

const filteredUsers = computed(() => {
  const kw = userKeyword.value.trim().toLowerCase()
  return users.value.filter((u) => {
    if (userRoleFilter.value && u.roleCode !== userRoleFilter.value) return false
    if (kw && !u.username.toLowerCase().includes(kw) && !(u.displayName || '').toLowerCase().includes(kw)) return false
    return true
  })
})

const filteredAudits = computed(() => {
  const kw = auditKeyword.value.trim().toLowerCase()
  if (!kw) return audits.value
  return audits.value.filter((a) => {
    const hay = `${a.operator} ${a.clientIp} ${a.action} ${a.target} ${a.detail}`.toLowerCase()
    return hay.includes(kw)
  })
})

const pagedAudits = computed(() => {
  const start = (auditPage.value - 1) * auditPageSize.value
  return filteredAudits.value.slice(start, start + auditPageSize.value)
})

function roleLabel(r: string) {
  return ({ SUPER_ADMIN: '超级管理员', OPERATOR: '运维操作员', VIEWER: '只读观察者' } as any)[r] || r
}
function roleClass(r: string) {
  return ({ SUPER_ADMIN: 'violet', OPERATOR: 'info', VIEWER: 'ok' } as any)[r] || 'info'
}

async function loadSecurity() {
  loadingSec.value = true
  try {
    sec.value = await registryApi.securitySummary()
  } catch {
  } finally {
    loadingSec.value = false
  }
}

async function loadUsers() {
  if (!props.isSuperAdmin) return
  loadingUsers.value = true
  try {
    users.value = await registryApi.listUsers()
  } catch (e: any) {
    ElMessage.error(e?.message || '加载用户列表失败')
  } finally {
    loadingUsers.value = false
  }
}

async function loadAudit() {
  loadingAudit.value = true
  try {
    audits.value = await registryApi.listAudit(auditCat.value, auditRisk.value, '')
    auditPage.value = 1
  } catch (e: any) {
    ElMessage.error(e?.message || '加载审计日志失败')
  } finally {
    loadingAudit.value = false
  }
}

function normalizeNsSelection(vals: string[]) {
  if (!vals.length) {
    userForm.nsList = ['*']
    return
  }
  if (vals.length > 1 && vals[vals.length - 1] === '*') {
    userForm.nsList = ['*']
  } else if (vals.length > 1 && vals.includes('*')) {
    userForm.nsList = vals.filter((x) => x !== '*')
  }
}

function genCreatePwd() {
  const pwd = generateStrongPassword(14)
  userForm.password = pwd
  copyText(pwd, '已生成高强度随机密码并复制到剪贴板')
}

function genResetPwd() {
  const pwd = generateStrongPassword(14)
  resetPwd.value = pwd
  copyText(pwd, '已生成高强度随机密码并复制到剪贴板')
}

function openCreateUser() {
  Object.assign(userForm, {
    id: 0, username: '', displayName: '', password: '',
    roleCode: 'OPERATOR', nsList: ['*'], pwdResetRequired: true, enabledBool: true,
  })
  userDialogVisible.value = true
}

function openEditUser(row: RegistryUserItem) {
  const parsedNs = (row.allowedNamespaces || '*')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  Object.assign(userForm, {
    id: row.id, username: row.username, displayName: row.displayName, password: '',
    roleCode: row.roleCode, nsList: parsedNs.length ? parsedNs : ['*'],
    pwdResetRequired: row.pwdResetRequired, enabledBool: row.status === 1,
  })
  userDialogVisible.value = true
}

async function submitUser() {
  savingUser.value = true
  const allowedNamespaces = userForm.nsList.length ? userForm.nsList.join(',') : '*'
  try {
    if (!userForm.id) {
      await registryApi.createUser({
        username: userForm.username.trim(),
        displayName: userForm.displayName.trim(),
        password: userForm.password,
        roleCode: userForm.roleCode,
        allowedNamespaces,
        pwdResetRequired: userForm.pwdResetRequired,
      })
      ElMessage.success('用户已创建')
    } else {
      await registryApi.updateUser(userForm.id, {
        displayName: userForm.displayName.trim(),
        roleCode: userForm.roleCode,
        allowedNamespaces,
        status: userForm.enabledBool ? 1 : 0,
      })
      ElMessage.success('用户权限已更新')
    }
    userDialogVisible.value = false
    loadUsers()
    loadSecurity()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存用户失败')
  } finally {
    savingUser.value = false
  }
}

async function onUserRowCmd(cmd: string, row: RegistryUserItem) {
  if (cmd === 'resetPwd') {
    resetTarget.value = row
    resetPwd.value = ''
    resetForce.value = true
    resetVisible.value = true
    return
  }
  if (cmd === 'revoke') {
    try {
      await ElMessageBox.confirm(`将立即吊销用户 ${row.username} 的全部在线会话，确认强制下线？`, '强制下线确认', {
        type: 'warning',
        confirmButtonText: '强制下线',
        cancelButtonText: '取消',
      })
      await registryApi.revokeUserSessions(row.id)
      ElMessage.success(`已强制下线 ${row.username}`)
      loadUsers()
    } catch {}
    return
  }
  if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm(`确认永久删除控制台用户 ${row.username}？`, '删除用户确认', {
        type: 'warning',
        confirmButtonText: '永久删除',
        cancelButtonText: '取消',
      })
      await registryApi.deleteUser(row.id)
      ElMessage.success('用户已删除')
      loadUsers()
      loadSecurity()
    } catch {}
  }
}

async function submitResetPwd() {
  if (!resetTarget.value) return
  resetting.value = true
  try {
    await registryApi.resetUserPassword(resetTarget.value.id, resetPwd.value, resetForce.value)
    ElMessage.success('密码已重置，旧会话已全部失效')
    resetVisible.value = false
    loadUsers()
  } catch (e: any) {
    ElMessage.error(e?.message || '重置密码失败')
  } finally {
    resetting.value = false
  }
}

function openAuditDetail(row: AuditLogItem) {
  activeAudit.value = row
  auditDetailVisible.value = true
}

function exportAuditCsv() {
  downloadCsv(
    `dwl-registry-audit-${new Date().toISOString().slice(0, 10)}.csv`,
    ['ID', '时间', '操作人', '角色', '来源IP', '分类', '动作', '风险等级', '结果', '目标对象', '审计详情'],
    filteredAudits.value.map((a) => [
      a.id, formatTimeStr(a.createTime), a.operator, a.roleCode, a.clientIp,
      a.category, a.action, a.riskLevel, a.result, a.target, a.detail,
    ])
  )
  ElMessage.success(`已导出 ${filteredAudits.value.length} 条审计记录`)
}

async function loadIntegrations() {
  if (!props.isSuperAdmin) return
  loadingInt.value = true
  try {
    integrations.value = await registryApi.listIntegrations()
  } catch (e: any) {
    ElMessage.error(e?.message || '加载应用集成列表失败')
  } finally {
    loadingInt.value = false
  }
}

function openCreateIntegration() {
  Object.assign(intForm, {
    id: 0, appKey: '', appName: '', rolesList: ['OPERATOR', 'VIEWER'],
    allowedNamespaces: '*', allowedOrigins: 'https://admin.example.com', remark: '',
    bidirectionalEnabled: true, gatewayBaseUrl: 'https://api.example.com',
    gatewayRoutePrefix: '/admin-api/registry-ops', gatewayAppId: 'dwl-registry-ops',
    gatewayAppKey: '', gatewayKeyConfigured: false,
  })
  intDialogVisible.value = true
}

function openEditIntegration(row: IntegratedAppItem) {
  Object.assign(intForm, {
    id: row.id,
    appKey: row.appKey,
    appName: row.appName,
    rolesList: (row.allowedRoles || 'VIEWER').split(',').map((s) => s.trim()).filter(Boolean),
    allowedNamespaces: row.allowedNamespaces || '*',
    allowedOrigins: row.allowedOrigins || '',
    remark: row.remark || '',
    bidirectionalEnabled: row.bidirectionalEnabled !== false,
    gatewayBaseUrl: row.gatewayBaseUrl || 'https://api.example.com',
    gatewayRoutePrefix: row.gatewayRoutePrefix || '/admin-api/registry-ops',
    gatewayAppId: row.gatewayAppId || 'dwl-registry-ops',
    gatewayAppKey: '',
    gatewayKeyConfigured: Boolean(row.gatewayKeyConfigured),
  })
  intDialogVisible.value = true
}

async function submitIntegration() {
  if (!intForm.appName.trim()) {
    ElMessage.warning('请填写集成应用名称')
    return
  }
  const allowedRoles = intForm.rolesList.length ? intForm.rolesList.join(',') : 'VIEWER'
  savingInt.value = true
  try {
    if (!intForm.id) {
      const res = await registryApi.createIntegration({
        appKey: intForm.appKey.trim() || undefined,
        appName: intForm.appName.trim(),
        allowedRoles,
        allowedNamespaces: intForm.allowedNamespaces.trim() || '*',
        allowedOrigins: intForm.allowedOrigins.trim(),
        remark: intForm.remark.trim(),
        bidirectionalEnabled: intForm.bidirectionalEnabled,
        gatewayBaseUrl: intForm.gatewayBaseUrl.trim(),
        gatewayRoutePrefix: intForm.gatewayRoutePrefix.trim(),
        gatewayAppId: intForm.gatewayAppId.trim(),
        gatewayAppKey: intForm.gatewayAppKey.trim() || undefined,
      })
      intDialogVisible.value = false
      revealedAppName.value = res.app.appName
      revealedAppKey.value = res.app.appKey
      revealedSecret.value = res.appSecret
      secretRevealVisible.value = true
      ElMessage.success('应用集成授权已创建')
    } else {
      await registryApi.updateIntegration(intForm.id, {
        appName: intForm.appName.trim(),
        allowedRoles,
        allowedNamespaces: intForm.allowedNamespaces.trim() || '*',
        allowedOrigins: intForm.allowedOrigins.trim(),
        remark: intForm.remark.trim(),
        bidirectionalEnabled: intForm.bidirectionalEnabled,
        gatewayBaseUrl: intForm.gatewayBaseUrl.trim(),
        gatewayRoutePrefix: intForm.gatewayRoutePrefix.trim(),
        gatewayAppId: intForm.gatewayAppId.trim(),
        gatewayAppKey: intForm.gatewayAppKey.trim() || undefined,
      })
      intDialogVisible.value = false
      ElMessage.success('集成应用与双向网关配置已更新')
    }
    loadIntegrations()
    loadSecurity()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存集成应用失败')
  } finally {
    savingInt.value = false
  }
}

async function testGateway(row: IntegratedAppItem) {
  testingGwId.value = row.id
  try {
    const res = await registryApi.testIntegrationGateway(row.id)
    if (res.ok) {
      ElMessage.success(`${res.message}（${res.latencyMs}ms）`)
    } else {
      ElMessage.error(res.message || '双向授权连通性验证失败')
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '双向测试失败')
  } finally {
    testingGwId.value = 0
  }
}

async function toggleIntegrationStatus(row: IntegratedAppItem, enabled: boolean) {
  try {
    await registryApi.updateIntegration(row.id, { status: enabled ? 1 : 0 })
    ElMessage.success(enabled ? `已启用集成应用 ${row.appKey}` : `已停用集成应用 ${row.appKey}（其联邦会话立即失效）`)
    loadIntegrations()
  } catch (e: any) {
    ElMessage.error(e?.message || '更新状态失败')
  }
}

async function onIntRowCmd(cmd: string, row: IntegratedAppItem) {
  if (cmd === 'copyKey') {
    copyText(row.appKey, '已复制 AppKey')
    return
  }
  if (cmd === 'rotate') {
    try {
      await ElMessageBox.confirm(`轮换 ${row.appKey} 的密钥后，旧密钥将立即失效。确认继续？`, '密钥轮换确认', {
        type: 'warning', confirmButtonText: '确认轮换', cancelButtonText: '取消',
      })
      const res = await registryApi.rotateIntegrationSecret(row.id)
      revealedAppName.value = res.app.appName
      revealedAppKey.value = res.app.appKey
      revealedSecret.value = res.appSecret
      secretRevealVisible.value = true
      loadIntegrations()
    } catch {}
    return
  }
  if (cmd === 'delete') {
    try {
      await ElMessageBox.confirm(`确认永久删除集成应用 ${row.appName} (${row.appKey})？`, '删除确认', {
        type: 'warning', confirmButtonText: '永久删除', cancelButtonText: '取消',
      })
      await registryApi.deleteIntegration(row.id)
      ElMessage.success('集成应用已删除')
      loadIntegrations()
      loadSecurity()
    } catch {}
  }
}

onMounted(() => {
  loadSecurity()
  loadIntegrations()
  loadUsers()
  loadAudit()
})
</script>

<style scoped lang="scss">
.sec-wrap {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.subtab-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.subtab-kpis {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  h3 { margin: 0; font-size: 15.5px; font-weight: 700; }
  .hint { font-size: 12px; color: var(--reg-ink-mute); }
}

.policy-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.policy-item {
  background: var(--reg-sunken);
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  padding: 14px 16px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  .k { font-size: 12px; font-weight: 600; color: var(--reg-ink-mute); }
  .v { font-size: 13px; font-weight: 700; color: var(--reg-ink); line-height: 1.45; }
  .sub { font-size: 11.5px; color: var(--reg-ink-mute); }
}

.form-grid-2 {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 12px;
}

.pwd-meter {
  width: 100%;
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 11.5px;
  font-weight: 600;
  .pwd-bar {
    flex: 1;
    height: 5px;
    border-radius: 999px;
    background: #e2e8f0;
    overflow: hidden;
  }
  .pwd-fill {
    height: 100%;
    border-radius: 999px;
    transition: width 180ms ease-out, background-color 180ms ease-out;
  }
}

.audit-detail-box {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--reg-line);
  border-radius: 12px;
  overflow: hidden;
  .ad-row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 14px;
    padding: 10px 14px;
    border-bottom: 1px solid var(--reg-line);
    font-size: 13px;
    &:nth-child(odd) { background: #f8fafd; }
    .k { color: var(--reg-ink-mute); font-weight: 600; flex-shrink: 0; }
    .v { color: var(--reg-ink); font-weight: 600; text-align: right; word-break: break-all; }
  }
  .ad-detail-block {
    padding: 12px 14px;
    background: #ffffff;
    .ad-lbl { font-size: 12px; font-weight: 700; color: var(--reg-ink-mute); margin-bottom: 8px; }
    .ad-pre {
      margin: 0;
      padding: 10px 12px;
      border-radius: 9px;
      background: var(--reg-sunken);
      font-size: 12.5px;
      line-height: 1.55;
      white-space: pre-wrap;
      word-break: break-all;
      max-height: 200px;
      overflow-y: auto;
    }
  }
}

@media (max-width: 1120px) {
  .policy-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
