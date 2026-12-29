<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { del, get, post, put } from '../../api/http'
import { toErrorMessage } from '../../utils/error'
import { showAppToast } from '../../utils/ui-feedback'
import ListPageShell from '../../components/list/ListPageShell.vue'
import CellTooltip from '../../components/list/CellTooltip.vue'
import EvaluatorConfigEditor from '../../components/evaluation/EvaluatorConfigEditor.vue'
import TraceDetailDrawer from '../../components/evaluation/TraceDetailDrawer.vue'
import { formatBeijingDateTime as formatDateTime } from '../../utils/datetime'

const route = useRoute()
const spaceId = computed(() => Number(route.params.spaceId))

interface VariantView {
  key: string
  group: 'CONTROL' | 'TREATMENT'
  targetId: number
  targetName: string
  promptVersionId?: number | null
  promptKey?: string | null
  promptVersionLabel?: string | null
}

interface ExperimentDetail {
  experiment: any
  variants: VariantView[]
  datasetName?: string | null
  totalSamples: number
  resultCount: number
  evaluatorConfigs: string
}

interface VariantStat {
  key: string
  group: string
  targetName: string
  promptVersionLabel?: string | null
  sampleCount: number
  scoredCount: number
  meanScore: number
  stdDevScore: number
  successRate: number
  avgDurationMs: number
  totalTokens: number
}

interface Comparison {
  treatmentKey: string
  controlKey: string
  pairedCount: number
  meanDifference: number
  stdDevDifference: number
  tStatistic: number
  degreesOfFreedom: number
  pValue: number
  ciLower: number
  ciUpper: number
  cohenDz: number
  significant: boolean
  winner: string
}

interface Analysis {
  experimentId: number
  status: string
  sampleCount: number
  alpha: number
  variants: VariantStat[]
  comparisons: Comparison[]
}

const MAX_TREATMENTS = 4
const ACTIVE_STATUSES = new Set(['RUNNING'])

const STATUS_LABELS: Record<string, string> = {
  DRAFT: '草稿',
  RUNNING: '运行中',
  PAUSED: '已暂停',
  COMPLETED: '已完成',
  FAILED: '失败',
}

const items = ref<ExperimentDetail[]>([])
const targets = ref<any[]>([])
const datasets = ref<any[]>([])
const promptKeys = ref<any[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const pagedItems = computed(() => {
  const start = (page.value - 1) * size.value
  return items.value.slice(start, start + size.value)
})
const pagination = computed(() => ({ page: page.value, size: size.value, total: items.value.length }))

// ================= 新建 / 编辑 =================

interface VariantForm {
  targetId: number | undefined
  promptKey: string
  promptVersionId: number | undefined
}

const dialogVisible = ref(false)
const saving = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  hypothesis: '',
  control: { targetId: undefined, promptKey: '', promptVersionId: undefined } as VariantForm,
  treatments: [{ targetId: undefined, promptKey: '', promptVersionId: undefined }] as VariantForm[],
  datasetId: undefined as number | undefined,
  evaluatorConfigs:
    '[{"type":"RULE_MATCH","config":{"keywords":[],"matchAll":false,"scoreOnMatch":100,"pattern":""},"weight":1}]',
})

/** promptKey → 该提示词的版本列表（按需加载）。 */
const promptVersions = reactive<Record<string, any[]>>({})
const promptVersionLoading = reactive<Record<string, boolean>>({})

async function loadPromptVersions(promptKey: string) {
  if (!promptKey) return
  if (promptVersions[promptKey]) return
  promptVersionLoading[promptKey] = true
  try {
    promptVersions[promptKey] =
      (await get<any[]>('/evaluation/prompts/list', {
        params: { spaceId: spaceId.value, promptKey },
      })) ?? []
  } catch (e: any) {
    promptVersions[promptKey] = []
    showAppToast(`加载提示词版本失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  } finally {
    promptVersionLoading[promptKey] = false
  }
}

function handlePromptKeyChange(variant: VariantForm) {
  variant.promptVersionId = undefined
  if (variant.promptKey) loadPromptVersions(variant.promptKey)
}

function versionsOf(variant: VariantForm) {
  return variant.promptKey ? promptVersions[variant.promptKey] ?? [] : []
}

function addTreatment() {
  if (form.treatments.length >= MAX_TREATMENTS) return
  form.treatments.push({ targetId: undefined, promptKey: '', promptVersionId: undefined })
}

function removeTreatment(index: number) {
  form.treatments.splice(index, 1)
}

function resetForm() {
  form.name = ''
  form.hypothesis = ''
  form.control = { targetId: undefined, promptKey: '', promptVersionId: undefined }
  form.treatments = [{ targetId: undefined, promptKey: '', promptVersionId: undefined }]
  form.datasetId = undefined
  form.evaluatorConfigs =
    '[{"type":"RULE_MATCH","config":{"keywords":[],"matchAll":false,"scoreOnMatch":100,"pattern":""},"weight":1}]'
}

function openCreateDialog() {
  editingId.value = null
  resetForm()
  dialogVisible.value = true
}

async function openEditDialog(row: ExperimentDetail) {
  const entity = row.experiment
  editingId.value = entity.id
  form.name = entity.name ?? ''
  form.hypothesis = entity.hypothesis ?? ''
  form.datasetId = entity.datasetId ?? undefined
  form.evaluatorConfigs = row.evaluatorConfigs || '[]'

  const control = row.variants.find((v) => v.key === 'CONTROL')
  form.control = {
    targetId: control?.targetId,
    promptKey: control?.promptKey ?? '',
    promptVersionId: control?.promptVersionId ?? undefined,
  }
  if (form.control.promptKey) await loadPromptVersions(form.control.promptKey)

  const treatments = row.variants.filter((v) => v.group === 'TREATMENT')
  form.treatments = treatments.map((v) => ({
    targetId: v.targetId,
    promptKey: v.promptKey ?? '',
    promptVersionId: v.promptVersionId ?? undefined,
  }))
  if (form.treatments.length === 0) {
    form.treatments = [{ targetId: undefined, promptKey: '', promptVersionId: undefined }]
  }
  for (const variant of form.treatments) {
    if (variant.promptKey) await loadPromptVersions(variant.promptKey)
  }
  dialogVisible.value = true
}

function validateForm(): string | null {
  if (!form.name.trim()) return '请填写实验名称'
  if (!form.control.targetId) return '请选择对照组 Agent'
  if (!form.datasetId) return '请选择评测集'
  if (form.treatments.length === 0) return '请至少配置一个实验组'
  for (let i = 0; i < form.treatments.length; i++) {
    if (!form.treatments[i].targetId) return `请选择实验组 ${i + 1} 的 Agent`
  }
  if (!form.evaluatorConfigs.trim()) return '请至少配置一个评分器'
  return null
}

async function submit() {
  const error = validateForm()
  if (error) {
    showAppToast(error, 'warning')
    return
  }
  const payload = {
    spaceId: spaceId.value,
    name: form.name.trim(),
    hypothesis: form.hypothesis.trim() || null,
    controlTargetId: form.control.targetId,
    controlPromptVersionId: form.control.promptVersionId ?? null,
    treatmentTargetIds: form.treatments.map((v) => v.targetId),
    treatmentPromptVersionIds: form.treatments.map((v) => v.promptVersionId ?? null),
    datasetId: form.datasetId,
    evaluatorConfigs: form.evaluatorConfigs,
  }
  saving.value = true
  try {
    if (editingId.value) {
      await put(`/evaluation/ab-experiments/${editingId.value}`, payload, { params: { spaceId: spaceId.value } })
      showAppToast('已保存实验配置', 'success')
    } else {
      await post('/evaluation/ab-experiments', payload)
      showAppToast('实验已创建，点击「启动」开始执行', 'success')
      page.value = 1
    }
    dialogVisible.value = false
    await load()
  } catch (e: any) {
    showAppToast(`保存失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  } finally {
    saving.value = false
  }
}

// ================= 列表 =================

/** 外部 Agent 必须配置离线 Endpoint 才能参与实验。 */
function hasOfflineEndpoint(target: any): boolean {
  let cfg: any = target?.adapterConfig
  if (typeof cfg === 'string') {
    try {
      cfg = JSON.parse(cfg)
    } catch {
      return false
    }
  }
  return typeof cfg?.endpoint === 'string' && cfg.endpoint.trim().length > 0
}

function statusTag(status?: string) {
  switch (status) {
    case 'RUNNING': return 'warning'
    case 'COMPLETED': return 'success'
    case 'FAILED': return 'danger'
    case 'PAUSED': return 'info'
    default: return 'info'
  }
}

function statusLabel(status?: string) {
  if (!status) return '—'
  return STATUS_LABELS[status] ?? status
}

function variantText(variant?: VariantView) {
  if (!variant) return '—'
  const version = variant.promptVersionLabel ? ` · ${variant.promptVersionLabel}` : ' · 自身提示词'
  return `${variant.targetName}${version}`
}

function controlText(row: ExperimentDetail) {
  return variantText(row.variants.find((v) => v.key === 'CONTROL'))
}

function treatmentText(row: ExperimentDetail) {
  const treatments = row.variants.filter((v) => v.group === 'TREATMENT')
  if (treatments.length === 0) return '—'
  return treatments.map((v) => variantText(v)).join('；')
}

async function loadOptions() {
  try {
    const [t, d, p] = await Promise.all([
      get<any[]>('/evaluation/targets', { params: { spaceId: spaceId.value } }),
      get<any[]>('/evaluation/datasets', { params: { spaceId: spaceId.value } }),
      get<any[]>('/evaluation/prompts/keys', { params: { spaceId: spaceId.value } }),
    ])
    targets.value = (t ?? []).filter((item) => item.targetType !== 'HTTP_AGENT' || hasOfflineEndpoint(item))
    datasets.value = d ?? []
    promptKeys.value = p ?? []
  } catch (e: any) {
    showAppToast(`加载选项失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  }
}

async function load(silent = false) {
  if (!Number.isFinite(spaceId.value)) {
    loading.value = false
    showAppToast('空间 ID 无效，请刷新页面', 'error')
    return
  }
  loading.value = true
  try {
    items.value = (await get<ExperimentDetail[]>('/evaluation/ab-experiments', {
      params: { spaceId: spaceId.value },
    })) ?? []
  } catch (e: any) {
    if (!silent) showAppToast(`加载失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  } finally {
    loading.value = false
    ensureAutoRefresh()
  }
}

let autoRefreshTimer: ReturnType<typeof setInterval> | null = null
let refreshing = false

function hasActiveExperiments() {
  return items.value.some((item) => ACTIVE_STATUSES.has(item.experiment?.status))
}

function stopAutoRefresh() {
  if (autoRefreshTimer) {
    clearInterval(autoRefreshTimer)
    autoRefreshTimer = null
  }
}

/** 有运行中的实验时自动轮询，全部结束后自动停止。 */
function ensureAutoRefresh() {
  if (!hasActiveExperiments() && !(detailVisible.value && ACTIVE_STATUSES.has(currentDetail.value?.experiment?.status))) {
    stopAutoRefresh()
    return
  }
  if (autoRefreshTimer) return
  autoRefreshTimer = setInterval(refreshTick, 4000)
}

async function refreshTick() {
  if (refreshing) return
  refreshing = true
  try {
    await load(true)
    if (detailVisible.value && currentDetail.value) {
      const latest = items.value.find((item) => item.experiment?.id === currentDetail.value?.experiment?.id)
      if (latest) currentDetail.value = latest
      await loadAnalysis(true)
      await loadResults(true)
    }
  } finally {
    refreshing = false
  }
}

async function startExperiment(row: ExperimentDetail) {
  const hasResults = (row.resultCount ?? 0) > 0
  try {
    await ElMessageBox.confirm(
      hasResults
        ? `将清空上一次 ${row.resultCount} 条结果并重新执行（${row.totalSamples} 条用例 × ${row.variants.length} 个变体）。是否继续？`
        : `将按当前配置执行 ${row.totalSamples} 条用例 × ${row.variants.length} 个变体。是否继续？`,
      '确认启动实验',
      { type: 'warning', confirmButtonText: '启动', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await post(`/evaluation/ab-experiments/${row.experiment.id}/start`, undefined, {
      params: { spaceId: spaceId.value },
    })
    showAppToast('实验已启动 — 异步执行中', 'success')
    await load()
  } catch (e: any) {
    showAppToast(`启动失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  }
}

async function cancelExperiment(row: ExperimentDetail) {
  try {
    await ElMessageBox.confirm('确定终止本次实验？已执行完成的用例结果会保留。', '确认终止', {
      type: 'warning',
      confirmButtonText: '终止',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await post(`/evaluation/ab-experiments/${row.experiment.id}/cancel`, undefined, {
      params: { spaceId: spaceId.value },
    })
    showAppToast('已终止实验', 'success')
    await load()
  } catch (e: any) {
    showAppToast(`终止失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  }
}

async function removeExperiment(row: ExperimentDetail) {
  try {
    await ElMessageBox.confirm('确定删除该实验及其全部结果？', '确认删除', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await del(`/evaluation/ab-experiments/${row.experiment.id}`, { params: { spaceId: spaceId.value } })
    showAppToast('已删除实验', 'success')
    if (currentDetail.value?.experiment?.id === row.experiment.id) detailVisible.value = false
    await load()
  } catch (e: any) {
    showAppToast(`删除失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  }
}

function handlePageChange(value: number) {
  page.value = value
}

function handleSizeChange(value: number) {
  size.value = value
  page.value = 1
}

// ================= 详情抽屉（显著性分析 + 样本结果） =================

const detailVisible = ref(false)
const currentDetail = ref<ExperimentDetail | null>(null)
const activeTab = ref<'analysis' | 'results'>('analysis')
const analysis = ref<Analysis | null>(null)
const analysisLoading = ref(false)
const resultRows = ref<any[]>([])
const resultsLoading = ref(false)
const variantFilter = ref<string>('ALL')
const traceDrawerVisible = ref(false)
const activeTraceId = ref<string | null>(null)

async function openDetail(row: ExperimentDetail) {
  currentDetail.value = row
  activeTab.value = 'analysis'
  variantFilter.value = 'ALL'
  detailVisible.value = true
  await Promise.all([loadAnalysis(), loadResults()])
  ensureAutoRefresh()
}

async function loadAnalysis(silent = false) {
  const id = currentDetail.value?.experiment?.id
  if (!id) return
  analysisLoading.value = true
  try {
    analysis.value = await get<Analysis>(`/evaluation/ab-experiments/${id}/analysis`, {
      params: { spaceId: spaceId.value },
    })
  } catch (e: any) {
    analysis.value = null
    if (!silent) showAppToast(`加载分析失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  } finally {
    analysisLoading.value = false
  }
}

async function loadResults(silent = false) {
  const id = currentDetail.value?.experiment?.id
  if (!id) return
  resultsLoading.value = true
  try {
    const samples = await get<any[]>(`/evaluation/ab-experiments/${id}/results`, {
      params: { spaceId: spaceId.value },
    })
    // 展平成「用例 × 变体」的行，便于按变体筛选与对比
    const rows: any[] = []
    ;(samples ?? []).forEach((sample, sampleIdx) => {
      ;(sample.variants ?? []).forEach((variant: any) => {
        rows.push({
          rowKey: `${sample.id}-${variant.key}`,
          sampleIndex: sampleIdx + 1,
          inputText: sample.inputText,
          ...variant,
        })
      })
    })
    resultRows.value = rows
  } catch (e: any) {
    resultRows.value = []
    if (!silent) showAppToast(`加载结果失败: ${toErrorMessage(e, '操作失败，请稍后重试')}`, 'error')
  } finally {
    resultsLoading.value = false
  }
}

const variantOptions = computed(() => (currentDetail.value?.variants ?? []).map((v) => ({
  value: v.key,
  label: v.key === 'CONTROL' ? `对照组 · ${variantText(v)}` : `${v.key.replace('TREATMENT_', '实验组 ')} · ${variantText(v)}`,
})))

const filteredResultRows = computed(() =>
  variantFilter.value === 'ALL'
    ? resultRows.value
    : resultRows.value.filter((row) => row.key === variantFilter.value),
)

function scoreText(value?: number | null) {
  return value == null ? '—' : Number(value).toFixed(1)
}

function scoreTagType(value?: number | null) {
  if (value == null) return 'info'
  if (value >= 80) return 'success'
  if (value >= 60) return 'warning'
  return 'danger'
}

function durationText(ms?: number | null) {
  if (ms == null) return '—'
  return ms < 1000 ? `${Math.round(ms)}ms` : `${(ms / 1000).toFixed(2)}s`
}

function previewText(value?: string | null, limit = 100) {
  if (!value) return '—'
  const text = String(value).replace(/\s+/g, ' ').trim()
  return text.length > limit ? `${text.slice(0, limit)}…` : text
}

/** t 值 / 效应量在零方差场景会非常大，展示时收敛成易读文本。 */
function statText(value?: number | null, digits = 3) {
  if (value == null) return '—'
  const num = Number(value)
  if (!Number.isFinite(num)) return '—'
  if (Math.abs(num) >= 1000) return num > 0 ? '>999' : '<-999'
  return num.toFixed(digits)
}

function pValueText(value?: number | null) {
  if (value == null) return '—'
  const num = Number(value)
  if (num === 0) return '<0.001'
  if (num < 0.001) return num.toExponential(2)
  return num.toFixed(4)
}

function ciText(row: Comparison) {
  return `[${statText(row.ciLower, 2)}, ${statText(row.ciUpper, 2)}]`
}

function winnerText(row: Comparison) {
  if (!row.significant) return '无显著差异'
  return row.winner === 'CONTROL' ? '对照组更优' : `${row.treatmentKey.replace('TREATMENT_', '实验组 ')} 更优`
}

function winnerTag(row: Comparison) {
  if (!row.significant) return 'info'
  return row.winner === 'CONTROL' ? 'warning' : 'success'
}

function variantLabel(key: string) {
  if (key === 'CONTROL') return '对照组'
  return key.replace('TREATMENT_', '实验组 ')
}

function evaluatorSummary(row: any) {
  const list = Array.isArray(row?.evaluatorScores) ? row.evaluatorScores : []
  if (list.length === 0) return ''
  return list
    .map((item: any) => `${item.type}: ${item.score ?? '—'}${item.reason ? `（${item.reason}）` : ''}`)
    .join('；')
}

function openTrace(row: any) {
  if (!row?.traceId) return
  activeTraceId.value = row.traceId
  traceDrawerVisible.value = true
}

watch(detailVisible, (visible) => {
  if (!visible) {
    currentDetail.value = null
    analysis.value = null
    resultRows.value = []
  }
})

onMounted(async () => {
  if (!Number.isFinite(spaceId.value)) {
    showAppToast('空间 ID 无效，请刷新页面', 'error')
    return
  }
  await loadOptions()
  await load()
})

onBeforeUnmount(stopAutoRefresh)
</script>

<template>
  <div class="page">
    <ListPageShell
      :pagination="items.length ? pagination : null"
      @page-change="handlePageChange"
      @size-change="handleSizeChange"
    >
      <template #header-left>
        <span class="panel-title">A/B 实验（{{ items.length }}）</span>
      </template>
      <template #header-right>
        <span v-if="hasActiveExperiments()" class="auto-refresh-hint">状态自动更新中…</span>
        <el-button size="small" type="primary" @click="openCreateDialog">+ 新建实验</el-button>
      </template>

      <el-table
        v-loading="loading"
        :data="pagedItems"
        stripe
        empty-text="暂无 A/B 实验，点击右上角「新建实验」"
        class="ab-table"
      >
        <el-table-column label="序号" width="80">
          <template #default="{ $index }">
            <span class="nowrap">{{ (page - 1) * size + $index + 1 }}</span>
          </template>
        </el-table-column>
        <el-table-column label="实验名称" min-width="200">
          <template #default="{ row }">
            <div class="name-cell">
              <CellTooltip :content="row.experiment.name" />
              <span class="name-cell__sub">
                {{ row.datasetName || '—' }} · {{ formatDateTime(row.experiment.createdAt) }}
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="对照组" min-width="170">
          <template #default="{ row }">
            <CellTooltip :content="controlText(row)" />
          </template>
        </el-table-column>
        <el-table-column label="实验组" min-width="170">
          <template #default="{ row }">
            <CellTooltip :content="treatmentText(row)" />
          </template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <el-tag :type="statusTag(row.experiment.status)" effect="plain" class="nowrap-tag">
              {{ statusLabel(row.experiment.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="结果" width="88">
          <template #default="{ row }">
            <span class="nowrap">{{ row.resultCount }} / {{ row.totalSamples }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="210">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click="openDetail(row)">分析</el-button>
            <el-button
              v-if="ACTIVE_STATUSES.has(row.experiment.status)"
              link
              type="warning"
              size="small"
              @click="cancelExperiment(row)"
            >终止</el-button>
            <el-button v-else link type="primary" size="small" @click="startExperiment(row)">
              {{ row.resultCount > 0 ? '重跑' : '启动' }}
            </el-button>
            <el-button
              link
              type="primary"
              size="small"
              :disabled="ACTIVE_STATUSES.has(row.experiment.status)"
              @click="openEditDialog(row)"
            >编辑</el-button>
            <el-button
              link
              type="danger"
              size="small"
              :disabled="ACTIVE_STATUSES.has(row.experiment.status)"
              @click="removeExperiment(row)"
            >删除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </ListPageShell>

    <!-- ============ 新建 / 编辑实验 ============ -->
    <el-dialog
      v-model="dialogVisible"
      :title="editingId ? '编辑 A/B 实验' : '新建 A/B 实验'"
      width="920px"
      top="4vh"
      class="app-form-dialog"
      :close-on-click-modal="false"
      destroy-on-close
    >
      <el-form :model="form" label-position="top" class="app-form">
        <section class="app-form-section">
          <div class="app-section-head">
            <span class="app-section-dot" />
            <div>
              <h4>基础信息</h4>
              <p>实验名称与假设，用于说明「想验证什么」</p>
            </div>
          </div>
          <div class="app-form-grid">
            <el-form-item label="实验名称" required class="app-span-6">
              <el-input v-model="form.name" maxlength="256" show-word-limit placeholder="例如：客服提示词 v2 对比 v1" />
            </el-form-item>
            <el-form-item label="评测集" required class="app-span-6">
              <el-select v-model="form.datasetId" filterable placeholder="选择评测集" style="width: 100%">
                <el-option
                  v-for="d in datasets"
                  :key="d.id"
                  :label="`${d.name}（${d.version ?? 'v1'} · ${d.totalSamples ?? 0} 条）`"
                  :value="d.id"
                />
              </el-select>
              <div v-if="datasets.length === 0" class="field-hint">还没有评测集，请先到「评测集管理」创建或导入样本。</div>
            </el-form-item>
            <el-form-item label="实验假设" class="app-span-12">
              <el-input
                v-model="form.hypothesis"
                type="textarea"
                :rows="2"
                maxlength="512"
                show-word-limit
                placeholder="例如：把系统提示词换成 v2 后，关键词命中率显著高于 v1"
              />
            </el-form-item>
          </div>
        </section>

        <section class="app-form-section">
          <div class="app-section-head">
            <span class="app-section-dot app-section-dot--blue" />
            <div>
              <h4>对照组</h4>
              <p>基准版本：可强制注入指定提示词版本，留空则沿用 Agent 自身提示词</p>
            </div>
          </div>
          <div class="app-form-grid">
            <el-form-item label="Agent" required class="app-span-4">
              <el-select v-model="form.control.targetId" filterable placeholder="选择 Agent" style="width: 100%">
                <el-option v-for="t in targets" :key="t.id" :label="t.name" :value="t.id" />
              </el-select>
            </el-form-item>
            <el-form-item label="提示词" class="app-span-4">
              <el-select
                v-model="form.control.promptKey"
                clearable
                placeholder="不注入（沿用 Agent 自身提示词）"
                style="width: 100%"
                @change="handlePromptKeyChange(form.control)"
              >
                <el-option
                  v-for="p in promptKeys"
                  :key="p.promptKey"
                  :label="`${p.name}（${p.versionCount ?? 0} 个版本）`"
                  :value="p.promptKey"
                />
              </el-select>
            </el-form-item>
            <el-form-item label="版本" class="app-span-4">
              <el-select
                v-model="form.control.promptVersionId"
                clearable
                :disabled="!form.control.promptKey"
                :loading="promptVersionLoading[form.control.promptKey]"
                placeholder="选择版本"
                style="width: 100%"
              >
                <el-option
                  v-for="v in versionsOf(form.control)"
                  :key="v.id"
                  :label="`${v.versionLabel}${v.status === 'ACTIVE' ? '（当前生效）' : ''}`"
                  :value="v.id"
                />
              </el-select>
            </el-form-item>
          </div>
        </section>

        <section class="app-form-section">
          <div class="app-section-head">
            <span class="app-section-dot app-section-dot--amber" />
            <div>
              <h4>实验组</h4>
              <p>最多 {{ MAX_TREATMENTS }} 个变体，同一条用例会并行跑完所有变体</p>
            </div>
            <el-button
              class="app-section-action"
              link
              type="primary"
              :disabled="form.treatments.length >= MAX_TREATMENTS"
              @click="addTreatment"
            >+ 添加实验组</el-button>
          </div>
          <div v-for="(variant, index) in form.treatments" :key="index" class="variant-card">
            <div class="variant-card__head">
              <span class="variant-card__tag">实验组 {{ index + 1 }}</span>
              <el-button
                v-if="form.treatments.length > 1"
                link
                type="danger"
                @click="removeTreatment(index)"
              >移除</el-button>
            </div>
            <div class="app-form-grid">
              <el-form-item label="Agent" required class="app-span-4">
                <el-select v-model="variant.targetId" filterable placeholder="选择 Agent" style="width: 100%">
                  <el-option v-for="t in targets" :key="t.id" :label="t.name" :value="t.id" />
                </el-select>
              </el-form-item>
              <el-form-item label="提示词" class="app-span-4">
                <el-select
                  v-model="variant.promptKey"
                  clearable
                  placeholder="不注入（沿用 Agent 自身提示词）"
                  style="width: 100%"
                  @change="handlePromptKeyChange(variant)"
                >
                  <el-option
                    v-for="p in promptKeys"
                    :key="p.promptKey"
                    :label="`${p.name}（${p.versionCount ?? 0} 个版本）`"
                    :value="p.promptKey"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="版本" class="app-span-4">
                <el-select
                  v-model="variant.promptVersionId"
                  clearable
                  :disabled="!variant.promptKey"
                  :loading="promptVersionLoading[variant.promptKey]"
                  placeholder="选择版本"
                  style="width: 100%"
                >
                  <el-option
                    v-for="v in versionsOf(variant)"
                    :key="v.id"
                    :label="`${v.versionLabel}${v.status === 'ACTIVE' ? '（当前生效）' : ''}`"
                    :value="v.id"
                  />
                </el-select>
              </el-form-item>
            </div>
          </div>
          <div v-if="targets.length === 0" class="field-hint">
            还没有可离线调用的 Agent，请先到「Agent 管理」创建。
          </div>
        </section>

        <section class="app-form-section app-form-section--last evaluator-section">
          <EvaluatorConfigEditor v-model="form.evaluatorConfigs" />
        </section>
      </el-form>
      <template #footer>
        <div class="app-form-footer">
          <span class="app-form-hint">创建后点击「启动」开始执行；同一条用例会并行跑完所有变体</span>
          <div>
            <el-button @click="dialogVisible = false">取消</el-button>
            <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
          </div>
        </div>
      </template>
    </el-dialog>

    <!-- ============ 实验详情：显著性分析 + 样本结果 ============ -->
    <el-drawer
      v-model="detailVisible"
      :title="currentDetail ? `实验详情 · ${currentDetail.experiment.name}` : '实验详情'"
      size="76%"
      destroy-on-close
    >
      <div v-if="currentDetail" class="detail-body">
        <el-descriptions :column="3" border size="small" class="detail-summary">
          <el-descriptions-item label="状态">
            <el-tag :type="statusTag(currentDetail.experiment.status)" size="small" effect="plain" class="nowrap-tag">
              {{ statusLabel(currentDetail.experiment.status) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="评测集">{{ currentDetail.datasetName || '—' }}</el-descriptions-item>
          <el-descriptions-item label="进度">
            {{ currentDetail.resultCount }} / {{ currentDetail.totalSamples }} 条用例
          </el-descriptions-item>
          <el-descriptions-item label="实验假设" :span="3">
            {{ currentDetail.experiment.hypothesis || '—' }}
          </el-descriptions-item>
        </el-descriptions>

        <el-tabs v-model="activeTab">
          <el-tab-pane label="显著性分析" name="analysis">
            <div v-loading="analysisLoading" class="analysis-body">
              <div class="analysis-block">
                <div class="analysis-block__title">变体统计</div>
                <el-table :data="analysis?.variants ?? []" stripe size="small" empty-text="暂无结果">
                  <el-table-column label="变体" width="110">
                    <template #default="{ row }">
                      <el-tag :type="row.key === 'CONTROL' ? 'info' : 'primary'" size="small" effect="plain">
                        {{ variantLabel(row.key) }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="Agent" min-width="150">
                    <template #default="{ row }"><CellTooltip :content="row.targetName" /></template>
                  </el-table-column>
                  <el-table-column label="提示词版本" min-width="120">
                    <template #default="{ row }">
                      <CellTooltip :content="row.promptVersionLabel || '自身提示词'" />
                    </template>
                  </el-table-column>
                  <el-table-column label="有分样本" width="100">
                    <template #default="{ row }">{{ row.scoredCount }} / {{ row.sampleCount }}</template>
                  </el-table-column>
                  <el-table-column label="平均分" width="100">
                    <template #default="{ row }">
                      <el-tag :type="scoreTagType(row.meanScore)" size="small" effect="plain">
                        {{ scoreText(row.meanScore) }}
                      </el-tag>
                    </template>
                  </el-table-column>
                  <el-table-column label="标准差" width="100">
                    <template #default="{ row }">{{ statText(row.stdDevScore, 2) }}</template>
                  </el-table-column>
                  <el-table-column label="成功率" width="100">
                    <template #default="{ row }">{{ statText(row.successRate, 1) }}%</template>
                  </el-table-column>
                  <el-table-column label="平均耗时" width="110">
                    <template #default="{ row }">{{ durationText(row.avgDurationMs) }}</template>
                  </el-table-column>
                  <el-table-column label="Token 合计" width="120">
                    <template #default="{ row }">{{ row.totalTokens }}</template>
                  </el-table-column>
                </el-table>
              </div>

              <div class="analysis-block">
                <div class="analysis-block__title">
                  配对 t 检验（显著性水平 α = {{ analysis?.alpha ?? 0.05 }}）
                </div>
                <el-table :data="analysis?.comparisons ?? []" stripe size="small" empty-text="暂无对比结果">
                  <el-table-column label="对比" min-width="160">
                    <template #default="{ row }">
                      {{ variantLabel(row.treatmentKey) }} vs {{ variantLabel(row.controlKey) }}
                    </template>
                  </el-table-column>
                  <el-table-column label="配对样本" width="100">
                    <template #default="{ row }">{{ row.pairedCount }}</template>
                  </el-table-column>
                  <el-table-column label="平均差值" width="110">
                    <template #default="{ row }">{{ statText(row.meanDifference, 2) }}</template>
                  </el-table-column>
                  <el-table-column label="t 值" width="100">
                    <template #default="{ row }">{{ statText(row.tStatistic) }}</template>
                  </el-table-column>
                  <el-table-column label="p 值" width="120">
                    <template #default="{ row }">
                      <strong :class="row.significant ? 'p-significant' : 'p-plain'">
                        {{ pValueText(row.pValue) }}
                      </strong>
                    </template>
                  </el-table-column>
                  <el-table-column label="95% 置信区间" width="170">
                    <template #default="{ row }">{{ ciText(row) }}</template>
                  </el-table-column>
                  <el-table-column label="效应量 dz" width="110">
                    <template #default="{ row }">{{ statText(row.cohenDz, 2) }}</template>
                  </el-table-column>
                  <el-table-column label="结论" min-width="150">
                    <template #default="{ row }">
                      <el-tag :type="winnerTag(row)" size="small" effect="plain" class="nowrap-tag">
                        {{ winnerText(row) }}
                      </el-tag>
                    </template>
                  </el-table-column>
                </el-table>
                <div class="analysis-hint">
                  配对样本不足 2 条时不做检验；p 值小于 α 判定为差异显著，效应量 dz 反映差异幅度。
                </div>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane label="样本结果" name="results">
            <div class="results-toolbar">
              <span>共 {{ resultRows.length }} 条（用例 × 变体）</span>
              <el-select v-model="variantFilter" size="small" style="width: 320px">
                <el-option label="全部变体" value="ALL" />
                <el-option v-for="opt in variantOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
            </div>
            <el-table
              v-loading="resultsLoading"
              :data="filteredResultRows"
              stripe
              size="small"
              empty-text="暂无样本结果，实验可能仍在执行"
            >
              <el-table-column label="用例" width="70">
                <template #default="{ row }"><span class="nowrap">#{{ row.sampleIndex }}</span></template>
              </el-table-column>
              <el-table-column label="输入" min-width="180">
                <template #default="{ row }">
                  <CellTooltip :content="row.inputText" :display="previewText(row.inputText)" />
                </template>
              </el-table-column>
              <el-table-column label="变体" width="110">
                <template #default="{ row }">
                  <el-tag :type="row.key === 'CONTROL' ? 'info' : 'primary'" size="small" effect="plain">
                    {{ variantLabel(row.key) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="输出" min-width="220">
                <template #default="{ row }">
                  <CellTooltip :content="row.output" :display="previewText(row.output)" />
                </template>
              </el-table-column>
              <el-table-column label="得分" width="90">
                <template #default="{ row }">
                  <el-tooltip v-if="evaluatorSummary(row)" :content="evaluatorSummary(row)" placement="top">
                    <el-tag :type="scoreTagType(row.weightedScore)" size="small" effect="plain">
                      {{ scoreText(row.weightedScore) }}
                    </el-tag>
                  </el-tooltip>
                  <el-tag v-else :type="scoreTagType(row.weightedScore)" size="small" effect="plain">
                    {{ scoreText(row.weightedScore) }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="耗时" width="90">
                <template #default="{ row }">{{ durationText(row.durationMs) }}</template>
              </el-table-column>
              <el-table-column label="状态" width="100">
                <template #default="{ row }">
                  <el-tooltip v-if="row.errorMessage" :content="row.errorMessage" placement="top">
                    <el-tag :type="row.success ? 'success' : 'danger'" size="small" effect="plain" class="nowrap-tag">
                      {{ row.success ? '成功' : '失败' }}
                    </el-tag>
                  </el-tooltip>
                  <el-tag v-else :type="row.success ? 'success' : 'danger'" size="small" effect="plain" class="nowrap-tag">
                    {{ row.success ? '成功' : '失败' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="链路" width="120" fixed="right">
                <template #default="{ row }">
                  <el-button v-if="row.traceId" link type="primary" size="small" @click="openTrace(row)">
                    查看 Trace
                  </el-button>
                  <span v-else class="muted">无 Trace</span>
                </template>
              </el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-drawer>

    <TraceDetailDrawer v-model="traceDrawerVisible" :trace-id="activeTraceId" />
  </div>
</template>

<style scoped>
.page { padding: 24px; max-width: 1240px; }
.panel-title { font-size: 14px; font-weight: 600; color: #0f172a; }
.auto-refresh-hint { font-size: 12px; color: #0f766e; margin-right: 8px; }
.nowrap { white-space: nowrap; }
.nowrap-tag { white-space: nowrap; }
.ab-table :deep(.el-table__header .cell) { white-space: nowrap; }
/* 序号列内容很短，收窄内边距避免表头被截断 */
.ab-table :deep(th:first-child .cell),
.ab-table :deep(td:first-child .cell) { padding-left: 8px; padding-right: 8px; }
.name-cell { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.name-cell__sub {
  font-size: 12px;
  color: #94a3b8;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.muted { color: #94a3b8; }
.field-hint { margin-top: 2px; font-size: 12px; color: #94a3b8; line-height: 1.6; }
.evaluator-section { background: #fff; }

.variant-card {
  padding: 10px 12px 2px;
  margin-bottom: 10px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #f8fafc;
}
.variant-card__head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}
.variant-card__tag {
  font-size: 12px;
  font-weight: 600;
  color: #0f766e;
}

.detail-body { padding: 0 8px 24px; }
.detail-summary { margin-bottom: 16px; }
.analysis-body { display: grid; gap: 18px; }
.analysis-block__title { margin-bottom: 8px; font-size: 13px; font-weight: 600; color: #334155; }
.analysis-hint { margin-top: 8px; font-size: 12px; color: #94a3b8; line-height: 1.6; }
.p-significant { color: #0f766e; }
.p-plain { color: #64748b; font-weight: 500; }

.results-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
  font-size: 13px;
  color: #64748b;
}
</style>
