<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '../../store/user'
import {
    addPreset,
    canBeSelfPreset,
    createIdCardRules,
    createPhoneRules,
    deletePreset,
    DEFAULT_PRESETS,
    ensureSelfPreset,
    filterPresets,
    loadPresets,
    normalizeCategory,
    normalizeIdCard,
    normalizePhone,
    PRESET_CATEGORIES,
    presetOptionsFor,
    resetPresets,
    SELF_CATEGORY,
    updatePreset,
    validatePreset
} from '../../utils/presetPassengers'

const userStore = useUserStore()
const keyword = ref('')
const selectedCategory = ref('全部')
const categoryFilters = ['全部', ...PRESET_CATEGORIES]
const CATEGORY_TAG_TYPES = {
    自己: 'primary',
    家人: 'success',
    朋友: 'warning',
    其他: 'info'
}
const presets = ref([])
const presetOptions = computed(() => presetOptionsFor(userStore.profile))

// 改动只落在内存副本时（storage 配额满/隐私模式），刷新页面就没了，必须让用户知道。
const NOT_PERSISTED = '仅暂存在当前页面，刷新后会丢失'

// 新增/编辑共用的表单对话框：打开时按模式装入数据，保存前统一走 validatePreset
const formVisible = ref(false)
const formMode = ref('add')
const formId = ref('')
const formRef = ref(null)
const form = ref({ name: '', idCard: '', phone: '', category: '家人' })
const formRules = {
    name: [{ required: true, whitespace: true, message: '姓名不能为空', trigger: 'blur' }],
    category: [{ required: true, message: '请选择关系分类', trigger: 'change' }],
    idCard: createIdCardRules(),
    phone: createPhoneRules()
}

const filtered = computed(() =>
    filterPresets(keyword.value, presets.value, selectedCategory.value)
)
const categoryCounts = computed(() => {
    const counts = { 全部: presets.value.length }
    for (const category of PRESET_CATEGORIES) {
        counts[category] = presets.value.filter(
            p => normalizeCategory(p.category) === category
        ).length
    }
    return counts
})
const hasSelf = computed(() =>
    presets.value.some(p => normalizeCategory(p.category) === SELF_CATEGORY)
)
const canAddSelf = computed(() => !hasSelf.value && canBeSelfPreset(userStore.profile))

function reload() {
    presets.value = loadPresets(presetOptions.value).map(p => ({ ...p }))
}

reload()
watch(
    [() => userStore.profile?.username, () => userStore.profile?.role],
    () => reload()
)

function openForm(mode, row) {
    formMode.value = mode
    if (mode === 'edit' && row) {
        formId.value = row.id
        form.value = {
            name: row.name,
            idCard: row.idCard,
            phone: row.phone,
            category: normalizeCategory(row.category)
        }
    } else {
        formId.value = ''
        form.value = { name: '', idCard: '', phone: '', category: '家人' }
    }
    formVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

async function saveForm() {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    const existing = presets.value.filter(p => p.id !== formId.value)
    const result = validatePreset(form.value, existing)
    if (result.error) {
        ElMessage.warning(result.error)
        return
    }
    const saved = formMode.value === 'edit'
        ? updatePreset(formId.value, result.value, presetOptions.value)
        : addPreset(result.value, presetOptions.value)
    if (!saved.ok) {
        ElMessage.error('该常用乘客已不存在，请刷新后重试')
        formVisible.value = false
        reload()
        return
    }
    if (saved.persisted) {
        ElMessage.success(formMode.value === 'edit' ? '常用乘客已更新' : '常用乘客已添加')
    } else {
        ElMessage.warning(`${formMode.value === 'edit' ? '常用乘客已更新' : '常用乘客已添加'}，但${NOT_PERSISTED}`)
    }
    formVisible.value = false
    reload()
}

function addSelf() {
    const ensured = ensureSelfPreset(userStore.profile, { force: true, syncFields: true })
    reload()
    if (ensured.persisted) {
        ElMessage.success('已添加本人到常用乘客')
    } else {
        ElMessage.warning(`已添加本人到常用乘客，但${NOT_PERSISTED}`)
    }
}

async function removeRow(row) {
    try {
        await ElMessageBox.confirm(`确认删除 ${row.name} 吗？`, '删除常用乘客', {
            type: 'warning',
            confirmButtonText: '删除',
            cancelButtonText: '取消'
        })
    } catch {
        return
    }
    const removed = deletePreset(row.id, presetOptions.value)
    reload()
    if (!removed.ok) {
        ElMessage.error('该常用乘客已不存在，请刷新后重试')
        return
    }
    if (removed.persisted) {
        ElMessage.success('常用乘客已删除')
    } else {
        ElMessage.warning(`常用乘客已删除，但${NOT_PERSISTED}`)
    }
}

async function restoreDefaults() {
    const canSelf = canBeSelfPreset(userStore.profile)
    let confirmText
    if (presetOptions.value.defaultEmpty) {
        confirmText = canSelf
            ? '确认恢复默认吗？将清空自定义条目并仅保留本人信息。'
            : '确认清空当前常用乘客吗？当前自定义条目会被覆盖。'
    } else {
        confirmText = canSelf
            ? `确认恢复为默认的 ${DEFAULT_PRESETS.length} 位常用乘客并保留本人信息吗？当前自定义条目会被覆盖。`
            : `确认恢复为默认的 ${DEFAULT_PRESETS.length} 位常用乘客吗？当前自定义条目会被覆盖。`
    }
    try {
        await ElMessageBox.confirm(
            confirmText,
            '恢复默认',
            { type: 'warning', confirmButtonText: '恢复默认', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    const reset = resetPresets(presetOptions.value)
    const ensured = ensureSelfPreset(userStore.profile)
    const persisted = reset.persisted && ensured.persisted
    reload()
    if (persisted) {
        ElMessage.success('已恢复默认常用乘客')
    } else {
        ElMessage.warning(`已恢复默认常用乘客，但${NOT_PERSISTED}`)
    }
}
</script>

<template>
    <div class="card">
        <h2 class="page-title">常用乘客</h2>
        <p class="muted" style="margin-top: -8px">
            管理购票时可直接填入的常用乘客，信息按当前账号保存在本机浏览器，不跨设备同步，也不写入订单后台。
        </p>

        <div class="toolbar">
            <el-input
                v-model="keyword"
                placeholder="按姓名或身份证号搜索"
                clearable
                style="width: 260px"
            />
            <el-button type="primary" @click="openForm('add')">新增乘客</el-button>
            <el-button @click="restoreDefaults">恢复默认</el-button>
            <el-button v-if="canAddSelf" plain @click="addSelf">添加本人信息</el-button>
        </div>

        <div class="category-bar">
            <el-radio-group v-model="selectedCategory" size="small">
                <el-radio-button
                    v-for="category in categoryFilters"
                    :key="category"
                    :value="category"
                >
                    {{ category }} ({{ categoryCounts[category] }})
                </el-radio-button>
            </el-radio-group>
        </div>

        <el-table :data="filtered" border size="small" empty-text="没有匹配的常用乘客">
            <el-table-column prop="name" label="姓名" width="140" />
            <el-table-column label="关系分类" width="100">
                <template #default="{ row }">
                    <el-tag size="small" :type="CATEGORY_TAG_TYPES[row.category] || 'info'">
                        {{ row.category }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column prop="idCard" label="身份证号" width="200" />
            <el-table-column prop="phone" label="手机号" width="140" />
            <el-table-column label="操作" width="140">
                <template #default="{ row }">
                    <el-button size="small" plain @click="openForm('edit', row)">编辑</el-button>
                    <el-button size="small" type="danger" plain @click="removeRow(row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <el-dialog
            v-model="formVisible"
            :title="formMode === 'edit' ? '编辑常用乘客' : '新增常用乘客'"
            width="460px"
            :close-on-click-modal="false"
        >
            <el-form ref="formRef" :model="form" :rules="formRules" label-width="90px">
                <el-form-item label="姓名" prop="name">
                    <el-input v-model="form.name" placeholder="乘船人姓名" maxlength="20" />
                </el-form-item>
                <el-form-item label="关系分类" prop="category">
                    <el-radio-group v-model="form.category">
                        <el-radio-button
                            v-for="category in PRESET_CATEGORIES"
                            :key="category"
                            :value="category"
                        >
                            {{ category }}
                        </el-radio-button>
                    </el-radio-group>
                </el-form-item>
                <el-form-item label="身份证号" prop="idCard">
                    <el-input
                        v-model="form.idCard"
                        placeholder="18 位身份证号"
                        maxlength="18"
                        @blur="form.idCard = normalizeIdCard(form.idCard)"
                    />
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input
                        v-model="form.phone"
                        placeholder="11 位手机号"
                        maxlength="11"
                        @blur="form.phone = normalizePhone(form.phone)"
                    />
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="formVisible = false">取消</el-button>
                <el-button type="primary" @click="saveForm">保存</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.toolbar {
    display: flex;
    align-items: center;
    gap: 10px;
    flex-wrap: wrap;
    margin-bottom: 12px;
}

.toolbar :deep(.el-button + .el-button) {
    margin-left: 0;
}

.category-bar {
    margin-bottom: 14px;
}
</style>
