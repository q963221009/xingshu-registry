<template>
  <div class="reg-card">
    <div class="list-toolbar">
      <div class="toolbar-filters">
        <button class="stat-chip" :class="{ active: statusFilter === 'ALL' }" @click="statusFilter = 'ALL'">
          <span class="chip-dot blue" />全部<span class="chip-count">{{ services.length }}</span>
        </button>
        <button class="stat-chip" :class="{ active: statusFilter === 'HEALTHY' }" @click="statusFilter = 'HEALTHY'">
          <span class="chip-dot green" />健康<span class="chip-count">{{ healthySvcCount }}</span>
        </button>
        <button class="stat-chip" :class="{ active: statusFilter === 'ABNORMAL' }" @click="statusFilter = 'ABNORMAL'">
          <span class="chip-dot coral" />异常<span class="chip-count">{{ abnormalSvcCount }}</span>
        </button>
        <button class="stat-chip" :class="{ active: statusFilter === 'PROTECTED' }" @click="statusFilter = 'PROTECTED'">
          <span class="chip-dot amber" />保护中<span class="chip-count">{{ protectedSvcCount }}</span>
        </button>

        <el-select v-model="groupFilter" style="width: 145px" placeholder="全部分组" clearable>
          <el-option label="全部分组" value="" />
          <el-option v-for="g in groupOptions" :key="g" :label="g" :value="g" />
        </el-select>
        <el-input v-model="keyword" placeholder="搜索服务名..." clearable style="width: 220px" @keyup.enter="loadServices" @clear="loadServices">
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
      </div>
      <div class="toolbar-actions">
        <span class="summary-mono mono">{{ totalHealthyInst }} / {{ totalInst }} 实例在线</span>
        <el-button :loading="loading" @click="loadServices">刷新</el-button>
      </div>
    </div>

    <el-table
      v-loading="loading"
      :data="filteredServices"
      row-key="serviceKey"
      stripe
      class="clickable-rows"
      @row-click="onRowClick"
    >
      <el-table-column prop="serviceName" label="服务名称" min-width="250" sortable>
        <template #default="{ row }">
          <div class="cell-main">
            <div class="cell-title-row">
              <span class="cell-title mono">{{ row.serviceName }}</span>
              <button class="copy-mini" title="复制服务名" @click.stop="copyText(row.serviceName)">
                <el-icon size="13"><CopyDocument /></el-icon>
              </button>
            </div>
            <span class="cell-sub mono">{{ row.groupName }} · {{ row.namespaceId }}</span>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="健康状态" width="210">
        <template #default="{ row }">
          <div class="health-bar-cell">
            <div class="hb-top">
              <span class="reg-pill" :class="rowHealthClass(row)" style="height: 22px; font-size: 11.5px">
                <i class="dot" />{{ row.healthyCount }} / {{ row.totalCount }}
              </span>
              <span v-if="row.protectTriggered" class="reg-pill warn" style="height: 20px; font-size: 11px">保护中</span>
              <span v-else class="mono hb-pct">{{ rowHealthPct(row) }}%</span>
            </div>
            <div class="hb-track">
              <div
                class="hb-fill"
                :class="rowHealthClass(row)"
                :style="{ width: `${rowHealthPct(row)}%` }"
              />
            </div>
          </div>
        </template>
      </el-table-column>

      <el-table-column label="推空阈值" width="105" align="right">
        <template #default="{ row }">
          <span class="mono" style="color: var(--reg-ink-mute)">{{ Math.round((row.protectThreshold ?? 0.3) * 100) }}%</span>
        </template>
      </el-table-column>

      <el-table-column label="版本 / 最近变更" width="165">
        <template #default="{ row }">
          <span class="mono" style="font-size: 12.5px; color: var(--reg-ink-mute)">
            r{{ row.revision }} · {{ formatTime(row.updatedAtMs) }}
          </span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="120" fixed="right" align="right">
        <template #default="{ row }">
          <el-button link type="primary" @click.stop="onRowClick(row)">治理详情</el-button>
        </template>
      </el-table-column>

      <template #empty>
        <el-empty description="当前命名空间暂无注册服务" :image-size="60" />
      </template>
    </el-table>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { CopyDocument, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { registryApi, type ServiceSummary } from '../api/registry'

const props = defineProps<{
  globalNs: string
  initialKeyword?: string
  initialFilter?: string
  refreshTick?: number
}>()

const emit = defineEmits<{
  (e: 'open-service', payload: { serviceName: string; namespaceId: string; groupName?: string }): void
}>()

const loading = ref(false)
const services = ref<ServiceSummary[]>([])
const keyword = ref(props.initialKeyword || '')
const groupFilter = ref('')
const statusFilter = ref<'ALL' | 'HEALTHY' | 'ABNORMAL' | 'PROTECTED'>(
  (props.initialFilter as any) || 'ALL'
)

const groupOptions = computed(() =>
  Array.from(new Set(services.value.map(s => s.groupName).filter(Boolean))).sort()
)

const isAbnormal = (s: ServiceSummary) => s.totalCount === 0 || s.healthyCount < s.totalCount

const healthySvcCount = computed(() => services.value.filter(s => s.totalCount > 0 && s.healthyCount === s.totalCount).length)
const abnormalSvcCount = computed(() => services.value.filter(isAbnormal).length)
const protectedSvcCount = computed(() => services.value.filter(s => s.protectTriggered).length)
const totalInst = computed(() => services.value.reduce((a, b) => a + (b.totalCount || 0), 0))
const totalHealthyInst = computed(() => services.value.reduce((a, b) => a + (b.healthyCount || 0), 0))

const filteredServices = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return services.value.filter(s => {
    if (groupFilter.value && s.groupName !== groupFilter.value) return false
    if (statusFilter.value === 'HEALTHY' && isAbnormal(s)) return false
    if (statusFilter.value === 'ABNORMAL' && !isAbnormal(s)) return false
    if (statusFilter.value === 'PROTECTED' && !s.protectTriggered) return false
    if (kw && !s.serviceName.toLowerCase().includes(kw) && !s.groupName.toLowerCase().includes(kw)) return false
    return true
  })
})

watch(() => props.globalNs, () => loadServices())
watch(() => props.initialKeyword, (v) => { if (v !== undefined) keyword.value = v })
watch(() => props.initialFilter, (v) => { if (v) statusFilter.value = v as any })
watch(() => props.refreshTick, () => loadServices())

async function loadServices() {
  loading.value = true
  try {
    services.value = await registryApi.listServices(props.globalNs, '')
  } catch (e: any) {
    ElMessage.error(e?.message || '加载服务列表失败')
  } finally {
    loading.value = false
  }
}

function onRowClick(row: ServiceSummary) {
  emit('open-service', {
    serviceName: row.serviceName,
    namespaceId: row.namespaceId,
    groupName: row.groupName,
  })
}

function rowHealthClass(row: ServiceSummary) {
  if (row.totalCount === 0) return 'err'
  if (row.healthyCount === row.totalCount) return 'ok'
  return row.healthyCount > 0 ? 'warn' : 'err'
}

function rowHealthPct(row: ServiceSummary) {
  if (!row.totalCount || row.totalCount <= 0) return 0
  return Math.min(100, Math.round((row.healthyCount / row.totalCount) * 100))
}

function formatTime(ms: number) {
  if (!ms) return '-'
  const sec = Math.max(0, Math.round((Date.now() - ms) / 1000))
  if (sec < 60) return `${sec}s 前`
  if (sec < 3600) return `${Math.floor(sec / 60)}m 前`
  return `${Math.floor(sec / 3600)}h 前`
}

async function copyText(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制服务名')
  } catch {}
}

onMounted(loadServices)
</script>

<style scoped lang="scss">
.clickable-rows :deep(.el-table__row) {
  cursor: pointer;
}
.health-bar-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding-right: 10px;
}
.hb-pct {
  font-size: 11.5px;
  color: var(--reg-ink-mute);
}
.summary-mono {
  font-size: 12px;
  color: var(--reg-ink-mute);
}
</style>
