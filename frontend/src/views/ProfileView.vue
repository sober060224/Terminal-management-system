<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { authApi } from '../api'
import { useUserStore } from '../store/user'
import { formatDateTime } from '../utils/format'
import { createPhoneRules, normalizePhone, syncSelfPreset } from '../utils/presetPassengers'

const store = useUserStore()
const loading = ref(false)
const saving = ref(false)
const changing = ref(false)

const profile = computed(() => store.profile)
const profileFormRef = ref(null)
const passwordFormRef = ref(null)
const form = reactive({
    name: '',
    phone: ''
})
const passwordForm = reactive({
    oldPassword: '',
    newPassword: '',
    confirmPassword: ''
})

function fillProfile() {
    form.name = profile.value && profile.value.name ? profile.value.name : ''
    form.phone = profile.value && profile.value.phone ? profile.value.phone : ''
}

async function loadProfile() {
    loading.value = true
    try {
        await store.load()
        fillProfile()
    } finally {
        loading.value = false
    }
}

function validateConfirmNewPassword(_rule, value, callback) {
    if (!value) return callback(new Error('请再次输入新密码'))
    if (value !== passwordForm.newPassword) return callback(new Error('两次输入的新密码不一致'))
    callback()
}

const profileRules = {
    name: [{ required: true, whitespace: true, message: '姓名不能为空', trigger: 'blur' }],
    phone: createPhoneRules()
}

const passwordRules = {
    oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
    newPassword: [
        { required: true, message: '请输入新密码', trigger: 'blur' },
        { min: 6, max: 50, message: '新密码长度为6-50字符', trigger: 'blur' }
    ],
    confirmPassword: [{ required: true, validator: validateConfirmNewPassword, trigger: ['blur', 'change'] }]
}

watch(() => passwordForm.newPassword, () => {
    if (passwordForm.confirmPassword) passwordFormRef.value?.validateField('confirmPassword').catch(() => {})
})

async function saveProfile() {
    const valid = await profileFormRef.value?.validate().catch(() => false)
    if (!valid) return
    saving.value = true
    try {
        const res = await authApi.updateProfile({ name: form.name.trim(), phone: normalizePhone(form.phone) })
        store.profile = res.data
        fillProfile()
        const synced = syncSelfPreset(res.data)
        if (synced.action === 'updated' && !synced.persisted) {
            ElMessage.warning('资料修改成功，但常用乘客中的本人信息仅暂存在当前页面，刷新后会丢失')
        } else {
            ElMessage.success('资料修改成功')
        }
    } catch (e) {
        ElMessage.error(e.message || '资料修改失败')
    } finally {
        saving.value = false
    }
}

async function changePassword() {
    const valid = await passwordFormRef.value?.validate().catch(() => false)
    if (!valid) return
    changing.value = true
    try {
        await authApi.changePassword({
            oldPassword: passwordForm.oldPassword,
            newPassword: passwordForm.newPassword
        })
        passwordForm.oldPassword = ''
        passwordForm.newPassword = ''
        passwordForm.confirmPassword = ''
        passwordFormRef.value?.clearValidate()
        ElMessage.success('密码修改成功')
    } catch (e) {
        ElMessage.error(e.message || '密码修改失败')
    } finally {
        changing.value = false
    }
}

onMounted(loadProfile)
</script>

<template>
    <div v-loading="loading" class="profile-page">
        <div class="card">
            <div class="section-head">
                <h2 class="page-title">个人中心</h2>
                <span class="muted">当前账号资料</span>
            </div>
            <el-descriptions v-if="profile" :column="3" border>
                <el-descriptions-item label="用户名">{{ profile.username }}</el-descriptions-item>
                <el-descriptions-item label="角色">{{ store.roleName }}</el-descriptions-item>
                <el-descriptions-item label="状态">{{ profile.status }}</el-descriptions-item>
                <el-descriptions-item label="姓名">{{ profile.name }}</el-descriptions-item>
                <el-descriptions-item label="手机号">{{ profile.phone }}</el-descriptions-item>
                <el-descriptions-item label="身份证号">{{ profile.idCard }}</el-descriptions-item>
                <el-descriptions-item label="注册时间" :span="3">{{ formatDateTime(profile.createTime) }}</el-descriptions-item>
            </el-descriptions>
            <el-empty v-else description="无法读取个人资料" />
        </div>

        <div class="card">
            <div class="section-head">
                <h2 class="page-title">修改资料</h2>
                <span class="muted">用户名、角色和身份证号不可自行修改</span>
            </div>
            <el-form ref="profileFormRef" :model="form" :rules="profileRules" label-width="90px" class="profile-form">
                <el-form-item label="姓名" prop="name">
                    <el-input v-model="form.name" maxlength="50" placeholder="请输入姓名" />
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input v-model="form.phone" maxlength="11" placeholder="请输入手机号" @blur="form.phone = normalizePhone(form.phone)" />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" :loading="saving" @click="saveProfile">保存资料</el-button>
                </el-form-item>
            </el-form>
        </div>

        <div class="card">
            <div class="section-head">
                <h2 class="page-title">修改密码</h2>
                <span class="muted">修改成功后旧密码失效，当前登录保持有效</span>
            </div>
            <el-form ref="passwordFormRef" :model="passwordForm" :rules="passwordRules" label-width="110px" class="profile-form">
                <el-form-item label="原密码" prop="oldPassword">
                    <el-input v-model="passwordForm.oldPassword" type="password" show-password />
                </el-form-item>
                <el-form-item label="新密码" prop="newPassword">
                    <el-input v-model="passwordForm.newPassword" type="password" show-password maxlength="50" />
                </el-form-item>
                <el-form-item label="确认新密码" prop="confirmPassword">
                    <el-input v-model="passwordForm.confirmPassword" type="password" show-password maxlength="50" />
                </el-form-item>
                <el-form-item>
                    <el-button type="primary" :loading="changing" @click="changePassword">修改密码</el-button>
                </el-form-item>
            </el-form>
        </div>
    </div>
</template>

<style scoped>
.profile-page {
    display: flex;
    flex-direction: column;
    gap: 14px;
}

.card {
    background: #fff;
    border-radius: 8px;
    padding: 20px;
}

.section-head {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    margin-bottom: 16px;
}

.page-title {
    margin: 0;
    font-size: 18px;
}

.profile-form {
    max-width: 520px;
}

.muted {
    color: #909399;
    font-size: 13px;
}
</style>
