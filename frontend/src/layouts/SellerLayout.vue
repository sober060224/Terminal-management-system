<script setup>
import { onBeforeUnmount, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LayoutShell from './LayoutShell.vue'
import { hasVisibleElementOverlay, resolveShortcutAction } from '../views/seller/checkInRules'

// 检票核验页与检票记录页各自挂载了 window 级快捷键监听（聚焦输入框 / 携带 scheduleId 跳转），
// 布局层在这些路径上直接让权，避免从其他售票子页切入后因父级监听早于子页注册而覆盖子页行为。
const SELF_HANDLED_CHECKIN_PATHS = new Set(['/seller/check-in', '/seller/check-ins'])

const route = useRoute()
const router = useRouter()

function handleShortcut(event) {
    if (event.defaultPrevented) return
    const currentPath = (route.path || '').replace(/\/+$/, '')
    if (SELF_HANDLED_CHECKIN_PATHS.has(currentPath)) return
    const action = resolveShortcutAction(event, {
        hasOpenDialog: hasVisibleElementOverlay(),
        allowEnter: false
    })
    if (action !== 'FOCUS_CHECKIN') return
    event.preventDefault()
    router.push('/seller/check-in')
}

onMounted(() => {
    window.addEventListener('keydown', handleShortcut)
})

onBeforeUnmount(() => {
    window.removeEventListener('keydown', handleShortcut)
})
</script>

<template>
    <LayoutShell role="SELLER"/>
</template>
