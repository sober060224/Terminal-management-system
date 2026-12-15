<script setup>
import { nextTick, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import AuthShell from '../components/AuthShell.vue'
import { useUserStore } from '../store/user'
import { LANDING } from '../router'

const store = useUserStore()
const route = useRoute()
const router = useRouter()

const formRef = ref(null)
const passwordInput = ref(null)
const form = reactive({ username: '', password: '', rememberMe: false })
const rules = {
    username: [{ required: true, whitespace: true, message: '请输入用户名', trigger: 'blur' }],
    password: [{ required: true, whitespace: true, message: '请输入密码', trigger: 'blur' }]
}
const loading = ref(false)
const errorText = ref('')

function applyUsernameQuery() {
    const raw = route.query.username
    const value = Array.isArray(raw) ? raw[0] : raw
    const username = typeof value === 'string' ? value.trim() : ''
    if (!username) return
    form.username = username
    nextTick(() => passwordInput.value?.focus())
}

onMounted(applyUsernameQuery)
watch(() => route.query.username, applyUsernameQuery, { flush: 'post' })

function resolvePostLoginTarget(rawRedirect, role) {
    const raw = Array.isArray(rawRedirect) ? rawRedirect[0] : rawRedirect
    const target = typeof raw === 'string' ? raw.trim() : ''
    // 从根路径 '/' 被拦截跳到 /login?redirect=%2F 属于通用入口，按登录后实际角色落地，
    // 避免管理员/售票员被误带进乘客端布局（保留 /admin/reports、/my-orders 等显式深链回跳）
    if (!target || target === '/' || target.startsWith('/login') || target.startsWith('/register')
        || !target.startsWith('/') || target.startsWith('//')) {
        return LANDING[role] || '/'
    }
    return target
}

async function submit() {
    if (loading.value) return
    errorText.value = ''
    loading.value = true
    try {
        const valid = await formRef.value?.validate().catch(() => false)
        if (!valid) return
        if (!form.password.trim()) {
            errorText.value = '请输入密码'
            return
        }
        await store.login({ username: form.username, password: form.password, rememberMe: form.rememberMe })
        ElMessage.success('登录成功')
        router.push(resolvePostLoginTarget(route.query.redirect, store.role))
    } catch (e) {
        errorText.value = e.message || '登录失败'
    } finally {
        loading.value = false
    }
}
</script>

<template>
    <AuthShell
        mode="login"
        title="欢迎登录"
        subtitle="请输入账号和密码进入客运系统"
    >
        <el-form
            ref="formRef"
            class="login-form"
            :model="form"
            :rules="rules"
            label-position="top"
            @submit.prevent="submit"
        >
            <el-form-item label="用户名" prop="username">
                <el-input
                    v-model="form.username"
                    size="large"
                    placeholder="用户名（4-20 字符）"
                    autocomplete="username"
                    minlength="4"
                    maxlength="20"
                />
            </el-form-item>
            <el-form-item label="密码" prop="password">
                <el-input
                    ref="passwordInput"
                    v-model="form.password"
                    size="large"
                    type="password"
                    placeholder="密码"
                    show-password
                    autocomplete="current-password"
                    @keyup.enter="submit"
                />
            </el-form-item>
            <el-form-item class="remember-item">
                <el-checkbox v-model="form.rememberMe" size="large">记住我 7 天</el-checkbox>
            </el-form-item>
            <el-alert
                v-if="errorText"
                class="login-alert"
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
                登录
            </el-button>
        </el-form>

        <template #footer>
            <p class="auth-foot">
                还没有账号？<router-link to="/register">注册乘客账号</router-link>
            </p>
        </template>
    </AuthShell>
</template>

<style scoped>
.remember-item {
    margin-top: -4px;
}

.login-form :deep(.el-checkbox) {
    height: 28px;
    color: #536d79;
}

.submit-btn.el-button--primary {
    width: 100%;
    height: 44px;
    margin-top: 4px;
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

@media (prefers-reduced-motion: reduce) {
    .submit-btn.el-button--primary {
        transition: none;
    }
}
</style>
