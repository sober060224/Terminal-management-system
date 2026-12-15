<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminUserApi } from '../../api'
import { usePaging } from '../../composables/usePaging'
import { useUserStore } from '../../store/user'
import { changesOwnRole } from './adminUserRules'
import { formatDateTime } from '../../utils/format'
import { createIdCardRules, createPhoneRules, normalizeIdCard, normalizePhone } from '../../utils/presetPassengers'

const store = useUserStore()
const formRef = ref(null)

const filters = reactive({
    username: '',
    name: '',
    role: ''
})

const {
    page, size, total, items, loading, error,
    load, changePage, changeSize, reload
} = usePaging(request => adminUserApi.list(request))

const dialogVisible = ref(false)
const dialogMode = ref('create')
const saving = ref(false)
const form = reactive({
    id: null,
    username: '',
    password: '',
    name: '',
    phone: '',
    idCard: '',
    role: 'SELLER'
})

const passwordVisible = ref(false)
const passwordSaving = ref(false)
const passwordTarget = ref(null)
const passwordForm = reactive({
    newPassword: ''
})

const actingId = ref(null)
const createRoles = [
    { value: 'ADMIN', label: '管理员' },
    { value: 'SELLER', label: '售票员' }
]
const editRoles = [
    { value: 'ADMIN', label: '管理员' },
    { value: 'SELLER', label: '售票员' },
    { value: 'PASSENGER', label: '乘客' }
]

function roleLabel(role) {
    return { ADMIN: '管理员', SELLER: '售票员', PASSENGER: '乘客' }[role] || role
}

function statusLabel(status) {
    return { ACTIVE: '启用', DISABLED: '禁用' }[status] || status
}

function queryParams() {
    const result = {
        username: filters.username.trim(),
        name: filters.name.trim()
    }
    if (filters.role) result.role = filters.role
    return result
}

async function loadPage() {
    await load(queryParams())
}

async function search() {
    await reload(queryParams())
}

async function resetFilters() {
    filters.username = ''
    filters.name = ''
    filters.role = ''
    await reload(queryParams())
}

async function handlePageChange(nextPage) {
    await changePage(nextPage, queryParams())
}

async function handleSizeChange(nextSize) {
    await changeSize(nextSize, queryParams())
}

function openCreate() {
    dialogMode.value = 'create'
    Object.assign(form, {
        id: null,
        username: '',
        password: '',
        name: '',
        phone: '',
        idCard: '',
        role: 'SELLER'
    })
    dialogVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

function openEdit(row) {
    dialogMode.value = 'edit'
    Object.assign(form, {
        id: row.id,
        username: row.username,
        password: '',
        name: row.name,
        phone: row.phone,
        idCard: row.idCard,
        role: row.role
    })
    dialogVisible.value = true
    nextTick(() => formRef.value?.clearValidate())
}

const formRules = computed(() => ({
    username: dialogMode.value === 'create'
        ? [
            { required: true, whitespace: true, message: '请输入用户名', trigger: 'blur' },
            { min: 4, max: 20, message: '用户名长度为4-20字符', trigger: 'blur' }
        ]
        : [],
    password: dialogMode.value === 'create'
        ? [
            { required: true, message: '请输入初始密码', trigger: 'blur' },
            { min: 6, max: 50, message: '密码长度为6-50字符', trigger: 'blur' }
        ]
        : [],
    name: [{ required: true, whitespace: true, message: '姓名不能为空', trigger: 'blur' }],
    phone: createPhoneRules(),
    idCard: createIdCardRules(),
    role: [{ required: true, message: '请选择角色', trigger: 'change' }]
}))

async function save() {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    const isCreate = dialogMode.value === 'create'
    saving.value = true
    try {
        if (isCreate) {
            await adminUserApi.create({
                username: form.username.trim(),
                password: form.password,
                name: form.name.trim(),
                phone: normalizePhone(form.phone),
                idCard: normalizeIdCard(form.idCard),
                role: form.role
            })
            ElMessage.success('用户创建成功')
        } else {
            if (changesOwnRole(store.profile, form)) {
                try {
                    await ElMessageBox.confirm(
                        '修改自己的角色后，当前 Session 会失效，需要重新登录。确认继续？',
                        '修改本人角色',
                        { type: 'warning', confirmButtonText: '确认修改', cancelButtonText: '取消' }
                    )
                } catch {
                    return
                }
            }
            const result = await adminUserApi.update(form.id, {
                name: form.name.trim(),
                phone: normalizePhone(form.phone),
                idCard: normalizeIdCard(form.idCard),
                role: form.role
            })
            if (store.profile && form.id === store.profile.id && result.data) {
                store.profile = result.data
            }
            ElMessage.success('用户信息修改成功')
        }
        dialogVisible.value = false
        if (isCreate) {
            await reload(queryParams())
        } else {
            await loadPage()
        }
    } catch (e) {
        ElMessage.error(e.message || '保存用户失败')
    } finally {
        saving.value = false
    }
}

function openPassword(row) {
    passwordTarget.value = row
    passwordForm.newPassword = ''
    passwordVisible.value = true
}

async function resetPassword() {
    if (!passwordForm.newPassword || passwordForm.newPassword.length < 6 || passwordForm.newPassword.length > 50) {
        ElMessage.warning('新密码长度为6-50字符')
        return
    }
    if (store.profile && passwordTarget.value && passwordTarget.value.id === store.profile.id) {
        try {
            await ElMessageBox.confirm(
                '重置本人密码后，当前 Session 会在下一次请求时失效，需要重新登录。确认继续？',
                '重置本人密码',
                { type: 'warning', confirmButtonText: '确认重置', cancelButtonText: '取消' }
            )
        } catch {
            return
        }
    }
    passwordSaving.value = true
    try {
        await adminUserApi.resetPassword(passwordTarget.value.id, { newPassword: passwordForm.newPassword })
        passwordVisible.value = false
        ElMessage.success('密码重置成功')
    } catch (e) {
        ElMessage.error(e.message || '密码重置失败')
    } finally {
        passwordSaving.value = false
    }
}

async function toggleStatus(row) {
    const next = row.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
    const action = next === 'DISABLED' ? '禁用' : '启用'
    try {
        await ElMessageBox.confirm(
            `确认${action}用户「${row.username}」？${next === 'DISABLED' ? '该用户下一次请求会失去登录态。' : ''}${store.profile && row.id === store.profile.id ? ' 这是当前登录账号。' : ''}`,
            `${action}用户`,
            { type: 'warning', confirmButtonText: `确认${action}`, cancelButtonText: '取消' }
        )
    } catch {
        return
    }
    actingId.value = row.id
    try {
        await adminUserApi.changeStatus(row.id, { status: next })
        ElMessage.success(`用户已${action}`)
        await loadPage()
    } catch (e) {
        ElMessage.error(e.message || `${action}用户失败`)
    } finally {
        actingId.value = null
    }
}

onMounted(loadPage)
</script>

<template>
    <div class="users-page">
        <div class="filter-panel">
            <el-form :inline="true" @submit.prevent @keyup.enter="search">
                <el-form-item label="用户名">
                    <el-input v-model="filters.username" clearable placeholder="用户名子串" style="width: 180px" />
                </el-form-item>
                <el-form-item label="姓名">
                    <el-input v-model="filters.name" clearable placeholder="姓名子串" style="width: 180px" />
                </el-form-item>
                <el-form-item label="角色">
                    <el-select v-model="filters.role" clearable placeholder="全部角色" style="width: 140px">
                        <el-option v-for="r in editRoles" :key="r.value" :label="r.label" :value="r.value" />
                    </el-select>
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" @click="search">查询</el-button>
                    <el-button @click="resetFilters">重置</el-button>
                    <el-button type="success" @click="openCreate">新增员工</el-button>
                </el-form-item>
            </el-form>
            <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" />
        </div>

        <div class="card">
            <el-table v-loading="loading" :data="items" border size="small" empty-text="暂无用户">
                <el-table-column prop="id" label="ID" width="52" />
                <el-table-column prop="username" label="用户名" min-width="116" show-overflow-tooltip />
                <el-table-column prop="name" label="姓名" min-width="92" show-overflow-tooltip />
                <el-table-column prop="role" label="角色" width="72">
                    <template #default="{ row }">{{ roleLabel(row.role) }}</template>
                </el-table-column>
                <el-table-column prop="phone" label="手机号" width="104" />
                <el-table-column prop="idCard" label="身份证号" min-width="144" show-overflow-tooltip />
                <el-table-column prop="status" label="状态" width="64">
                    <template #default="{ row }">
                        <el-tag :type="row.status === 'ACTIVE' ? 'success' : 'danger'" size="small">
                            {{ statusLabel(row.status) }}
                        </el-tag>
                    </template>
                </el-table-column>
                <el-table-column prop="createTime" label="创建时间" width="148">
                    <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
                </el-table-column>
                <el-table-column label="操作" width="184" fixed="right">
                    <template #default="{ row }">
                        <div class="table-actions">
                            <el-button size="small" type="primary" plain @click="openEdit(row)">编辑</el-button>
                            <el-button size="small" type="warning" plain @click="openPassword(row)">重置密码</el-button>
                            <el-button
                                size="small"
                                plain
                                :type="row.status === 'ACTIVE' ? 'danger' : 'success'"
                                :loading="actingId === row.id"
                                @click="toggleStatus(row)"
                            >
                                {{ row.status === 'ACTIVE' ? '禁用' : '启用' }}
                            </el-button>
                        </div>
                    </template>
                </el-table-column>
            </el-table>
            <el-pagination
                class="pagination"
                layout="total, sizes, prev, pager, next"
                :current-page="page"
                :page-size="size"
                :page-sizes="[10, 20, 50, 100]"
                :total="total"
                @current-change="handlePageChange"
                @size-change="handleSizeChange"
            />
        </div>

        <el-dialog
            v-model="dialogVisible"
            :title="dialogMode === 'create' ? '新增员工' : '编辑用户'"
            width="560px"
            :close-on-click-modal="false"
        >
            <el-form ref="formRef" :model="form" :rules="formRules" label-width="90px">
                <el-form-item label="用户名" prop="username">
                    <el-input v-model="form.username" :disabled="dialogMode === 'edit'" maxlength="20" />
                </el-form-item>
                <el-form-item v-if="dialogMode === 'create'" label="初始密码" prop="password">
                    <el-input v-model="form.password" type="password" show-password maxlength="50" />
                </el-form-item>
                <el-form-item label="姓名" prop="name">
                    <el-input v-model="form.name" maxlength="50" />
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input v-model="form.phone" maxlength="11" @blur="form.phone = normalizePhone(form.phone)" />
                </el-form-item>
                <el-form-item label="身份证号" prop="idCard">
                    <el-input v-model="form.idCard" maxlength="18" @blur="form.idCard = normalizeIdCard(form.idCard)" />
                </el-form-item>
                <el-form-item label="角色" prop="role">
                    <el-select v-model="form.role" class="full-width">
                        <el-option
                            v-for="r in dialogMode === 'create' ? createRoles : editRoles"
                            :key="r.value"
                            :label="r.label"
                            :value="r.value"
                        />
                    </el-select>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button @click="dialogVisible = false">取消</el-button>
                <el-button type="primary" :loading="saving" @click="save">保存</el-button>
            </template>
        </el-dialog>

        <el-dialog v-model="passwordVisible" title="重置密码" width="420px" :close-on-click-modal="false">
            <p class="muted">目标用户：{{ passwordTarget && passwordTarget.username }}</p>
            <el-input v-model="passwordForm.newPassword" type="password" show-password maxlength="50" placeholder="请输入新密码" />
            <template #footer>
                <el-button @click="passwordVisible = false">取消</el-button>
                <el-button type="primary" :loading="passwordSaving" @click="resetPassword">确认重置</el-button>
            </template>
        </el-dialog>
    </div>
</template>

<style scoped>
.users-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.card {
    background: #fff;
    border-radius: 8px;
    padding: 18px;
}

.pagination {
    margin-top: 16px;
    justify-content: flex-end;
}

.muted {
    color: #909399;
    font-size: 13px;
}
</style>
