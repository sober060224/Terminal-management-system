<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '../api'
import AuthShell from '../components/AuthShell.vue'
import {
    createIdCardRules,
    createPhoneRules,
    ensureSelfPreset,
    normalizeIdCard,
    normalizePhone
} from '../utils/presetPassengers'
import { evaluatePasswordStrength } from '../utils/passwordStrength'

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
const passwordStrength = computed(() => evaluatePasswordStrength(form.password))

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
    if (loading.value) return
    errorText.value = ''
    loading.value = true
    try {
        const valid = await formRef.value?.validate().catch(() => false)
        if (!valid) return
        const res = await authApi.register({
            username: form.username,
            password: form.password,
            name: form.name,
            phone: normalizePhone(form.phone),
            idCard: normalizeIdCard(form.idCard)
        })
        const responseData = res?.data && typeof res.data === 'object' ? res.data : {}
        const returnedUsername = typeof responseData.username === 'string'
            ? responseData.username.trim()
            : ''
        const username = returnedUsername || form.username.trim()
        const ensured = ensureSelfPreset({ ...responseData, username }, { force: true })
        if (ensured.action !== 'skipped' && ensured.persisted) {
            ElMessage.success('注册成功，已将本人加入常用乘客，请登录')
        } else if (ensured.action !== 'skipped' && !ensured.persisted) {
            ElMessage.warning('注册成功，但本机浏览器存储受限，未能自动加入常用乘客，请登录')
        } else {
            ElMessage.success('注册成功，请登录')
        }
        router.push({
            path: '/login',
            query: { username }
        })
    } catch (e) {
        errorText.value = e.message || '注册失败'
    } finally {
        loading.value = false
    }
}
</script>

<template>
    <AuthShell
        mode="register"
        title="注册乘客账号"
        subtitle="注册后默认以乘客身份登录，并自动收录本人至常用乘客"
        :wide="true"
    >
        <el-form
            ref="formRef"
            class="register-form"
            :model="form"
            :rules="rules"
            label-position="top"
            @submit.prevent="submit"
        >
            <div class="register-grid">
                <el-form-item class="span-2" label="用户名" prop="username">
                    <el-input
                        v-model="form.username"
                        size="large"
                        placeholder="4-20 字符，用于登录"
                        autocomplete="username"
                        minlength="4"
                        maxlength="20"
                    />
                </el-form-item>
                <el-form-item label="密码" prop="password">
                    <el-input
                        v-model="form.password"
                        size="large"
                        type="password"
                        show-password
                        autocomplete="new-password"
                    />
                    <div
                        class="strength-meter"
                        :data-level="passwordStrength.level"
                        aria-label="密码强度"
                    >
                        <div class="strength-bars" aria-hidden="true">
                            <span
                                v-for="index in 3"
                                :key="index"
                                class="strength-segment"
                                :class="{ active: index <= passwordStrength.level }"
                            />
                        </div>
                        <span class="strength-label" aria-live="polite">
                            {{ passwordStrength.label }}
                        </span>
                    </div>
                </el-form-item>
                <el-form-item label="确认密码" prop="confirmPassword">
                    <el-input
                        v-model="form.confirmPassword"
                        size="large"
                        type="password"
                        show-password
                        autocomplete="new-password"
                    />
                </el-form-item>
                <el-form-item label="姓名" prop="name">
                    <el-input
                        v-model="form.name"
                        size="large"
                        placeholder="真实姓名"
                        autocomplete="name"
                    />
                </el-form-item>
                <el-form-item label="手机号" prop="phone">
                    <el-input
                        v-model="form.phone"
                        size="large"
                        placeholder="11 位手机号"
                        autocomplete="tel"
                        maxlength="11"
                        @blur="form.phone = normalizePhone(form.phone)"
                    />
                </el-form-item>
                <el-form-item class="span-2" label="身份证号" prop="idCard">
                    <el-input
                        v-model="form.idCard"
                        size="large"
                        placeholder="18 位身份证号"
                        autocomplete="off"
                        maxlength="18"
                        show-word-limit
                        @blur="form.idCard = normalizeIdCard(form.idCard)"
                    />
                </el-form-item>
            </div>

            <el-alert
                v-if="errorText"
                :title="errorText"
                type="error"
                :closable="false"
                show-icon
            />
            <el-button
                type="primary"
                size="large"
                class="submit-btn"
                :loading="loading"
                @click="submit"
            >
                注册
            </el-button>
        </el-form>

        <template #footer>
            <p class="auth-foot">
                已有账号？<router-link to="/login">返回登录</router-link>
            </p>
        </template>
    </AuthShell>
</template>

<style scoped>
.register-grid {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    column-gap: 14px;
    row-gap: 2px;
}

.span-2 {
    grid-column: 1 / -1;
}

.strength-meter {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
    min-height: 16px;
    margin-top: 5px;
}

.strength-bars {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 4px;
    flex: 1;
}

.strength-segment {
    height: 4px;
    border-radius: 999px;
    background: #dfe9ed;
    transition: background-color 0.2s ease;
}

.strength-label {
    width: 16px;
    color: #7a909a;
    font-size: 12px;
    font-weight: 700;
    line-height: 1;
    text-align: right;
}

.strength-meter[data-level='1'] .strength-segment.active {
    background: #DC2626;
}

.strength-meter[data-level='1'] .strength-label {
    color: #DC2626;
}

.strength-meter[data-level='2'] .strength-segment.active {
    background: #D97706;
}

.strength-meter[data-level='2'] .strength-label {
    color: #D97706;
}

.strength-meter[data-level='3'] .strength-segment.active {
    background: #0F766E;
}

.strength-meter[data-level='3'] .strength-label {
    color: #0F766E;
}

.submit-btn.el-button--primary {
    width: 100%;
    height: 44px;
    margin-top: 2px;
    border: 0;
    border-radius: 10px;
    color: #ffffff;
    background: linear-gradient(120deg, #0b4f6c 0%, #0e7490 100%);
    box-shadow: 0 8px 18px rgba(11, 79, 108, 0.24);
    font-size: 15px;
    font-weight: 700;
    letter-spacing: 0.04em;
    transition: transform 0.18s ease, box-shadow 0.18s ease, filter 0.18s ease;
}

.submit-btn.el-button--primary:hover,
.submit-btn.el-button--primary:focus-visible {
    background: linear-gradient(120deg, #0a455e 0%, #0c6882 100%);
    box-shadow: 0 10px 22px rgba(11, 79, 108, 0.3);
    filter: saturate(1.08);
    transform: translateY(-1px);
}

.submit-btn.el-button--primary.is-loading {
    transform: none;
}

.auth-foot {
    margin: 0;
    color: #667d88;
    font-size: 13px;
    text-align: center;
}

.auth-foot a {
    color: #0e7490;
    font-weight: 600;
    text-decoration: none;
}

.auth-foot a:hover {
    text-decoration: underline;
}

@media (max-width: 640px) {
    .register-grid {
        grid-template-columns: minmax(0, 1fr);
    }

    .span-2 {
        grid-column: auto;
    }
}

@media (prefers-reduced-motion: reduce) {
    .strength-segment,
    .submit-btn.el-button--primary {
        transition: none;
    }
}
</style>
