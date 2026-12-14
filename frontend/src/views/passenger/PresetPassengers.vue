<script setup>
import { computed, nextTick, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
    addPreset,
    deletePreset,
    DEFAULT_PRESETS,
    PHONE_PATTERN,
    filterPresets,
    isValidIdCard,
    loadPresets,
    resetPresets,
    updatePreset,
    validatePreset
} from '../../utils/presetPassengers'

const keyword = ref('')
const presets = ref([])

// 改动只落在内存副本时（storage 配额满/隐私模式），刷新页面就没了，必须让用户知道。
const NOT_PERSISTED = '仅暂存在当前页面，刷新后会丢失'

// 新增/编辑共用的表单对话框：打开时按模式装入数据，保存前统一走 validatePreset
const formVisible = ref(false)
const formMode = ref('add')
const formId = ref('')
const formRef = ref(null)
const form = ref({ name: '', idCard: '', phone: '' })
const formRules = {
    name: [{ required: true, whitespace: true, message: '姓名不能为空', trigger: 'blur' }],
    idCard: [{
        required: true,
        validator: (_rule, value, callback) => (
            isValidIdCard(value)
                ? callback()
                : callback(new Error('身份证号格式不正确，请核对前 17 位与校验位'))
        ),
        trigger: 'blur'
    }],
    phone: [{
        required: true,
        validator: (_rule, value, callback) => (
            PHONE_PATTERN.test((value || '').trim())
                ? callback()
                : callback(new Error('手机号格式不正确，应为 11 位，1 开头且第二位为 3 至 9'))
        ),
        trigger: 'blur'
    }]
}

const filtered = computed(() => filterPresets(keyword.value, presets.value))

function reload() {
    presets.value = loadPresets().map(p => ({ ...p }))
}

reload()

function openForm(mode, row) {
    formMode.value = mode
    if (mode === 'edit' && row) {
        formId.value = row.id
        form.value = { name: row.name, idCard: row.idCard, phone: row.phone }
    } else {
        formId.value = ''
        form.value = { name: '', idCard: '', phone: '' }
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
        ? updatePreset(formId.value, result.value)
        : addPreset(result.value)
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
    const removed = deletePreset(row.id)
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
    try {
        await ElMessageBox.confirm(
            `确认恢复为默认的 ${DEFAULT_PRESETS.length} 位常用乘客吗？当前自定义条目会被覆盖。`,
            '恢复默认',
            { type: 'warning', confirmButtonText: '恢复默认', cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    const reset = resetPresets()
    reload()
    if (reset.persisted) {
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
            管理购票时可直接填入的常用乘客，信息保存在本机浏览器，不写入订单后台。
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
        </div>

        <el-table :data="filtered" border size="small" empty-text="没有匹配的常用乘客">
            <el-table-column prop="name" label="姓名" width="140" />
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
                <el-form-item label="身份证号" prop="idCard">
                    <el-input
                        v-model="form.idCard"
                        placeholder="18 位身份证号"
                        maxlength="18"
                    />
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input v-model="form.phone" placeholder="11 位手机号" maxlength="11" />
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
    margin-bottom: 14px;
}
</style>
