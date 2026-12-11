<script setup>
// 演示辅助的常用乘客列表选择器：浏览、新增、编辑、删除。
// 数据由 utils/presetPassengers.js 的 store 负责（localStorage 持久化），这里只管界面与校验提示。
import { ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
    loadPresets,
    addPreset,
    updatePreset,
    deletePreset,
    validatePreset,
} from '../utils/presetPassengers'

const props = defineProps({
    modelValue: { type: Boolean, default: false },
})
const emit = defineEmits(['update:modelValue', 'fill'])

const presets = ref([])
// 表单弹窗：mode 为 'add' 或 'edit'，空字符串表示不打开
const formVisible = ref(false)
const formMode = ref('add')
const formId = ref('')
const form = ref({ name: '', idCard: '', phone: '' })

function open() {
    presets.value = loadPresets().map(p => ({ ...p }))
}

function close() {
    emit('update:modelValue', false)
}

watch(() => props.modelValue, v => { if (v) open() }, { immediate: true })

function openForm(mode, row) {
    formMode.value = mode
    formId.value = mode === 'edit' ? row.id : ''
    form.value = {
        name: mode === 'edit' ? row.name : '',
        idCard: mode === 'edit' ? row.idCard : '',
        phone: mode === 'edit' ? row.phone : '',
    }
    formVisible.value = true
}

function saveForm() {
    const checked = validatePreset(form.value, presets.value)
    if (checked.error) {
        ElMessage.error(checked.error)
        return
    }
    if (formMode.value === 'add') {
        addPreset(checked.value)
        ElMessage.success('已添加常用乘客')
    } else {
        updatePreset(formId.value, checked.value)
        ElMessage.success('已保存修改')
    }
    presets.value = loadPresets().map(p => ({ ...p }))
    formVisible.value = false
}

async function remove(row) {
    try {
        await ElMessageBox.confirm(`确定删除常用乘客「${row.name}」吗？`, '删除确认', {
            type: 'warning',
            confirmButtonText: '删除',
            cancelButtonText: '取消',
        })
    } catch {
        return
    }
    deletePreset(row.id)
    presets.value = loadPresets().map(p => ({ ...p }))
    ElMessage.success('已删除')
}

function fill(row) {
    // 填入是否成功由调用方判断（可能没有空行、或该身份证已在别的行用过），
    // 调用方回调 true 才关闭弹窗。
    emit('fill', { ...row }, ok => {
        if (ok) close()
    })
}
</script>

<template>
    <el-dialog
        :model-value="modelValue"
        title="选择乘客"
        width="680px"
        @update:model-value="close"
    >
        <el-table :data="presets" border size="small" empty-text="暂无常用乘客">
            <el-table-column prop="name" label="姓名" width="110" />
            <el-table-column prop="idCard" label="身份证号" width="190" />
            <el-table-column prop="phone" label="手机号" width="130" />
            <el-table-column label="操作" min-width="150">
                <template #default="{ row }">
                    <el-button size="small" type="primary" plain @click="fill(row)">填入</el-button>
                    <el-button size="small" @click="openForm('edit', row)">编辑</el-button>
                    <el-button size="small" type="danger" plain @click="remove(row)">删除</el-button>
                </template>
            </el-table-column>
        </el-table>

        <template #footer>
            <el-button @click="close">关闭</el-button>
            <el-button type="primary" @click="openForm('add')">新增乘客</el-button>
        </template>

        <el-dialog
            v-model="formVisible"
            :title="formMode === 'add' ? '新增乘客' : '编辑乘客'"
            width="460px"
            append-to-body
        >
            <div class="field">
                <span class="label">姓名</span>
                <el-input v-model="form.name" placeholder="乘船人姓名" />
            </div>
            <div class="field">
                <span class="label">身份证号</span>
                <el-input v-model="form.idCard" placeholder="18 位身份证号" maxlength="18" />
            </div>
            <div class="field">
                <span class="label">手机号</span>
                <el-input v-model="form.phone" placeholder="11 位手机号" maxlength="11" />
            </div>
            <template #footer>
                <el-button @click="formVisible = false">取消</el-button>
                <el-button type="primary" @click="saveForm">保存</el-button>
            </template>
        </el-dialog>
    </el-dialog>
</template>

<style scoped>
.field {
    margin-bottom: 12px;
}

.label {
    display: block;
    font-size: 13px;
    color: #606266;
    margin-bottom: 6px;
}
</style>
