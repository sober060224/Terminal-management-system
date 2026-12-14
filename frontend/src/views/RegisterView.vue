<script setup>
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '../api'
import {
    createIdCardRules,
    createPhoneRules,
    ensureSelfPreset,
    normalizeIdCard,
    normalizePhone
} from '../utils/presetPassengers'

const router = useRouter()
const formRef = ref(null)
const form = reactive({
    username: '',
    password: '',
    confirmPassword: '',
    name: '',
    phone: '',
    idCard: ''
})
const loading = ref(false)
const errorText = ref('')

function validateConfirmPassword(_rule, value, callback) {
    if (!value) return callback(new Error('请再次输入密码'))
    if (value !== form.password) return callback(new Error('两次输入的密码不一致'))
    callback()
}

const rules = {
    username: [
        { required: true, whitespace: true, message: '请输入用户名', trigger: 'blur' },
        { min: 4, max: 20, message: '用户名长度为4-20字符', trigger: 'blur' }
    ],
    password: [
        { required: true, message: '请输入密码', trigger: 'blur' },
        { min: 6, max: 50, message: '密码长度为6-50字符', trigger: 'blur' }
    ],
    confirmPassword: [{ required: true, validator: validateConfirmPassword, trigger: ['blur', 'change'] }],
    name: [{ required: true, whitespace: true, message: '请输入姓名', trigger: 'blur' }],
    phone: createPhoneRules(),
    idCard: createIdCardRules()
}

watch(() => form.password, () => {
    if (form.confirmPassword) formRef.value?.validateField('confirmPassword').catch(() => {})
})

async function submit() {
    errorText.value = ''
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    loading.value = true
    try {
        const res = await authApi.register({
            username: form.username,
            password: form.password,
            name: form.name,
            phone: normalizePhone(form.phone),
            idCard: normalizeIdCard(form.idCard)
        })
        const ensured = ensureSelfPreset(res.data, { force: true })
        if (ensured.action !== 'skipped' && ensured.persisted) {
            ElMessage.success('注册成功，已将本人加入常用乘客，请登录')
        } else if (ensured.action !== 'skipped' && !ensured.persisted) {
            ElMessage.warning('注册成功，但本机浏览器存储受限，未能自动加入常用乘客，请登录')
        } else {
            ElMessage.success('注册成功，请登录')
        }
        router.push('/login')
    } catch (e) {
        errorText.value = e.message || '注册失败'
    } finally {
        loading.value = false
    }
}
</script>

<template>
    <div class="auth-page">
        <div class="auth-card wide">
            <h2 class="auth-title">注册乘客账号</h2>
            <p class="auth-sub">注册后默认以乘客身份登录</p>

            <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="submit">
                <el-form-item label="用户名" prop="username">
                    <el-input v-model="form.username" placeholder="4-20 字符，用于登录" minlength="4" maxlength="20"/>
                </el-form-item>
                <el-form-item label="密码" prop="password">
                    <el-input v-model="form.password" type="password" show-password/>
                </el-form-item>
                <el-form-item label="确认密码" prop="confirmPassword">
                    <el-input v-model="form.confirmPassword" type="password" show-password/>
                </el-form-item>
                <el-form-item label="姓名" prop="name">
                    <el-input v-model="form.name" placeholder="真实姓名"/>
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input v-model="form.phone" placeholder="11 位手机号" maxlength="11" @blur="form.phone = normalizePhone(form.phone)"/>
                </el-form-item>
                <el-form-item label="身份证号" prop="idCard">
                    <el-input v-model="form.idCard" placeholder="18 位身份证" maxlength="18" @blur="form.idCard = normalizeIdCard(form.idCard)"/>
                </el-form-item>
                <el-alert v-if="errorText" :title="errorText" type="error" :closable="false" show-icon/>
                <el-button type="primary" class="submit" :loading="loading" @click="submit">
                    注册
                </el-button>
            </el-form>

            <p class="auth-foot">已有账号？<router-link to="/login">返回登录</router-link></p>
        </div>
    </div>
</template>

<style scoped>
.wide {
    width: 420px;
}

.submit {
    width: 100%;
    margin-top: 12px;
}
</style>
