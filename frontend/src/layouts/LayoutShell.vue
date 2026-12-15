<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore, ROLE_NAMES } from '../store/user'
import { navigationFor } from '../navigation'

// 三端共用这套外壳，差别只在菜单和配色：role 由各自的 layout 传进来。
const props = defineProps({
    role: { type: String, required: true }
})

const WORKSPACE_LABELS = {
    ADMIN: '管理工作台',
    SELLER: '售票工作台',
    PASSENGER: '乘客工作台'
}

const store = useUserStore()
const route = useRoute()
const router = useRouter()

const mediaQuery = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(max-width: 768px)')
    : null
const isMobile = ref(Boolean(mediaQuery && mediaQuery.matches))
const drawerOpen = ref(false)

function onMediaChange(event) {
    isMobile.value = event.matches
    if (!event.matches) {
        drawerOpen.value = false
    }
}

onMounted(() => {
    if (mediaQuery) {
        isMobile.value = mediaQuery.matches
        mediaQuery.addEventListener('change', onMediaChange)
    }
})

onBeforeUnmount(() => {
    if (mediaQuery) {
        mediaQuery.removeEventListener('change', onMediaChange)
    }
})

watch(() => route.path, () => {
    drawerOpen.value = false
})

// 菜单唯一来源是 navigation.js；这里不恢复按角色写死的数组（PR #8 审阅 P2-7）。
const menus = computed(() => navigationFor(props.role))
const workspaceLabel = computed(() => WORKSPACE_LABELS[props.role] || '工作台')

const profilePath = computed(() => ({
    ADMIN: '/admin/profile',
    SELLER: '/seller/profile',
    PASSENGER: '/profile'
}[props.role] || '/'))

async function handleLogout() {
    await store.logout()
    router.push('/login')
}

function handleCommand(command) {
    if (command === 'admin-home') {
        router.push('/admin')
        return
    }
    if (command === 'profile') {
        router.push(profilePath.value)
        return
    }
    handleLogout()
}

const displayName = computed(() => {
    const profile = store.profile
    const name = (profile && (profile.name || profile.username)) || '访客'
    return String(name).trim() || '访客'
})
const avatarInitial = computed(() => Array.from(displayName.value)[0] || '访')
const displayRoleName = computed(() => ROLE_NAMES[store.role] || ROLE_NAMES[props.role] || '访客')
</script>

<template>
    <el-container class="layout" :class="'role-' + props.role.toLowerCase()">
        <el-aside v-if="!isMobile" width="220px" class="aside">
            <div class="brand">
                <svg
                    class="brand-mark"
                    width="36"
                    height="36"
                    viewBox="0 0 36 36"
                    xmlns="http://www.w3.org/2000/svg"
                    aria-hidden="true"
                >
                    <path d="M18 3.5 29.5 8.8v9.4c0 6.4-4.5 11-11.5 13.8-7-2.8-11.5-7.4-11.5-13.8V8.8z" fill="none" stroke="rgba(255,255,255,0.55)" stroke-width="1.4" stroke-linejoin="round"/>
                    <path d="M10 22h16l-4 6h-8z" fill="#E6F4FA"/>
                    <path d="M13 16h10l2.5 5h-15z" fill="#FFFFFF"/>
                    <path d="M16.5 11.5h3v4.5h-3z" fill="#93C5FD"/>
                    <path d="M10 29c2-1 4-1 6 0s4 1 6 0 3-1 4.5-.3" fill="none" stroke="#93C5FD" stroke-width="1.4" stroke-linecap="round"/>
                </svg>
                <div class="brand-copy">
                    <div class="brand-title">轮渡码头</div>
                    <span class="brand-role">{{ ROLE_NAMES[props.role] }}</span>
                </div>
            </div>
            <el-menu
                :default-active="route.path"
                router
                class="menu"
                background-color="transparent"
                text-color="#DBE4F0"
                active-text-color="#ffffff"
            >
                <el-menu-item v-for="m in menus" :key="m.path" :index="m.path">
                    <el-icon><component :is="m.icon"/></el-icon>
                    <span>{{ m.title }}</span>
                </el-menu-item>
            </el-menu>
        </el-aside>

        <el-drawer
            v-if="isMobile"
            v-model="drawerOpen"
            direction="ltr"
            size="232px"
            :with-header="false"
            class="nav-drawer no-print"
            :class="'role-' + props.role.toLowerCase()"
        >
            <nav id="mobile-nav-drawer" aria-label="主导航" class="drawer-nav">
                <div class="brand">
                    <svg
                        class="brand-mark"
                        width="36"
                        height="36"
                        viewBox="0 0 36 36"
                        xmlns="http://www.w3.org/2000/svg"
                        aria-hidden="true"
                    >
                        <path d="M18 3.5 29.5 8.8v9.4c0 6.4-4.5 11-11.5 13.8-7-2.8-11.5-7.4-11.5-13.8V8.8z" fill="none" stroke="rgba(255,255,255,0.55)" stroke-width="1.4" stroke-linejoin="round"/>
                        <path d="M10 22h16l-4 6h-8z" fill="#E6F4FA"/>
                        <path d="M13 16h10l2.5 5h-15z" fill="#FFFFFF"/>
                        <path d="M16.5 11.5h3v4.5h-3z" fill="#93C5FD"/>
                        <path d="M10 29c2-1 4-1 6 0s4 1 6 0 3-1 4.5-.3" fill="none" stroke="#93C5FD" stroke-width="1.4" stroke-linecap="round"/>
                    </svg>
                    <div class="brand-copy">
                        <div class="brand-title">轮渡码头</div>
                        <span class="brand-role">{{ ROLE_NAMES[props.role] }}</span>
                    </div>
                </div>
                <el-menu
                    :default-active="route.path"
                    router
                    class="menu"
                    background-color="transparent"
                    text-color="#DBE4F0"
                    active-text-color="#ffffff"
                    @select="drawerOpen = false"
                >
                    <el-menu-item v-for="m in menus" :key="m.path" :index="m.path">
                        <el-icon><component :is="m.icon"/></el-icon>
                        <span>{{ m.title }}</span>
                    </el-menu-item>
                </el-menu>
            </nav>
        </el-drawer>

        <el-container class="main-shell">
            <el-header class="header">
                <div class="header-left">
                    <button
                        v-if="isMobile"
                        type="button"
                        class="menu-toggle no-print"
                        :aria-label="drawerOpen ? '关闭导航菜单' : '打开导航菜单'"
                        :aria-expanded="String(drawerOpen)"
                        aria-controls="mobile-nav-drawer"
                        @click="drawerOpen = !drawerOpen"
                    >
                        <el-icon><Menu/></el-icon>
                    </button>
                    <span class="workspace-label">{{ workspaceLabel }}</span>
                    <span class="crumb-divider" aria-hidden="true">/</span>
                    <div class="crumb">{{ route.meta.title || '首页' }}</div>
                </div>
                <div class="header-right">
                    <el-button
                        v-if="store.role === 'ADMIN' && props.role !== 'ADMIN'"
                        size="small"
                        type="primary"
                        plain
                        @click="router.push('/admin')"
                    >返回管理工作台</el-button>
                    <el-dropdown @command="handleCommand">
                        <span class="user">
                            <span class="user-avatar" aria-hidden="true">{{ avatarInitial }}</span>
                            <span class="user-name">{{ displayName }}</span>
                            <el-tag class="user-role-tag" size="small" type="info" effect="plain" disable-transitions>
                                {{ displayRoleName }}
                            </el-tag>
                            <el-icon><ArrowDown/></el-icon>
                        </span>
                        <template #dropdown>
                            <el-dropdown-menu>
                                <el-dropdown-item
                                    v-if="store.role === 'ADMIN' && props.role !== 'ADMIN'"
                                    command="admin-home"
                                >返回管理工作台</el-dropdown-item>
                                <el-dropdown-item command="profile">个人中心</el-dropdown-item>
                                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
                            </el-dropdown-menu>
                        </template>
                    </el-dropdown>
                </div>
            </el-header>

            <el-main class="main">
                <router-view :key="$route.path"/>
            </el-main>
        </el-container>
    </el-container>
</template>

<style scoped>
.layout {
    height: 100vh;
    min-width: 0;
}

.main-shell {
    min-width: 0;
    min-height: 0;
}

.aside {
    display: flex;
    flex-direction: column;
    overflow: hidden;
    background-color: var(--ferry-aside-admin);
    background-image: var(--ferry-aside-admin-gradient);
    color: #fff;
}

.role-passenger .aside {
    background-color: var(--ferry-aside-passenger);
    background-image: var(--ferry-aside-passenger-gradient);
}

.role-seller .aside {
    background-color: var(--ferry-aside-seller);
    background-image: var(--ferry-aside-seller-gradient);
}

.drawer-nav {
    min-height: 100%;
    display: flex;
    flex-direction: column;
    color: #fff;
    background-color: var(--ferry-aside-admin);
    background-image: var(--ferry-aside-admin-gradient);
}

:global(.nav-drawer .el-drawer__body) {
    padding: 0;
}

:global(.nav-drawer.role-passenger .drawer-nav) {
    background-color: var(--ferry-aside-passenger);
    background-image: var(--ferry-aside-passenger-gradient);
}

:global(.nav-drawer.role-seller .drawer-nav) {
    background-color: var(--ferry-aside-seller);
    background-image: var(--ferry-aside-seller-gradient);
}

.brand {
    display: flex;
    align-items: center;
    gap: 11px;
    flex-shrink: 0;
    padding: 16px 16px 14px;
    border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.brand-mark {
    width: 36px;
    height: 36px;
    flex: 0 0 auto;
}

.brand-copy {
    min-width: 0;
    display: flex;
    flex-direction: column;
    align-items: flex-start;
    gap: 5px;
}

.brand-title {
    font-size: 16px;
    font-weight: 700;
    letter-spacing: 0.04em;
    line-height: 1.2;
}

.brand-role {
    color: rgba(255, 255, 255, 0.68);
    font-size: 11px;
    font-weight: 500;
    line-height: 1.3;
}

.menu {
    flex: 1 1 auto;
    min-height: 0;
    overflow-x: hidden;
    overflow-y: auto;
    padding: 8px 0 12px;
    border-right: none;
    background-color: transparent;
}

.menu :deep(.el-menu-item) {
    position: relative;
    height: 44px;
    line-height: 44px;
    margin: 2px 10px;
    padding: 0 12px;
    border-radius: 8px;
    color: #DBE4F0;
    transition: background-color 0.18s ease, color 0.18s ease, box-shadow 0.18s ease;
}

.menu :deep(.el-menu-item .el-icon) {
    margin-right: 8px;
    font-size: 16px;
}

.menu :deep(.el-menu-item:hover) {
    background-color: rgba(255, 255, 255, 0.09);
    color: #FFFFFF;
}

.menu :deep(.el-menu-item.is-active) {
    background-color: rgba(255, 255, 255, 0.12);
    color: #FFFFFF;
    font-weight: 700;
    box-shadow: inset 3px 0 0 #93C5FD;
}

.header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    height: 60px;
    padding: 0 20px;
    background: var(--ferry-bg-surface);
    border-bottom: 1px solid var(--ferry-border);
}

.header-left {
    display: flex;
    align-items: center;
    gap: 10px;
    min-width: 0;
}

.header-right {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    flex-shrink: 0;
}

.menu-toggle {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 34px;
    height: 34px;
    padding: 0;
    border: 1px solid var(--ferry-border);
    border-radius: var(--ferry-radius-md);
    background: var(--ferry-primary-soft);
    color: var(--ferry-primary);
    cursor: pointer;
    flex-shrink: 0;
    transition: background-color 0.18s ease, border-color 0.18s ease;
}

.menu-toggle:hover {
    border-color: #9EC8DA;
    background: #D9EEF7;
}

.workspace-label {
    display: inline-flex;
    align-items: center;
    flex-shrink: 0;
    color: var(--ferry-text-muted);
    font-size: 13px;
    font-weight: 500;
    line-height: 1.2;
}

.crumb-divider {
    flex-shrink: 0;
    color: #94A3B8;
    font-size: 12px;
}

.crumb {
    min-width: 0;
    font-size: 15px;
    font-weight: 600;
    color: var(--ferry-text-regular);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.user {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    padding: 4px 8px;
    border: 0;
    border-radius: 8px;
    background: transparent;
    cursor: pointer;
    color: var(--ferry-text-primary);
    white-space: nowrap;
    transition: background-color 0.18s ease;
}

.user:hover {
    background: #F1F5F9;
}

.user-avatar {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 28px;
    height: 28px;
    flex-shrink: 0;
    border-radius: 50%;
    background: var(--ferry-primary);
    color: #FFFFFF;
    font-size: 13px;
    font-weight: 700;
    line-height: 1;
}

.user-name {
    max-width: 120px;
    color: var(--ferry-text-primary);
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
}

.user-role-tag {
    height: 20px;
    padding: 0 6px;
    border-color: transparent;
    border-radius: 4px;
    background-color: #F1F5F9;
    color: #475569;
    font-weight: 600;
}

.main {
    --el-main-padding: 20px;
    min-height: 0;
    min-width: 0;
    padding: 20px;
    background: var(--ferry-bg-page-canvas);
}

@media (max-width: 768px) {
    .header {
        gap: 8px;
        padding: 0 12px;
    }

    .main {
        --el-main-padding: 12px;
        padding: 12px;
    }

    .workspace-label,
    .crumb-divider,
    .user-role-tag {
        display: none;
    }

    .user {
        gap: 6px;
        padding: 4px 6px;
    }

    .user-name {
        max-width: 88px;
    }
}

@media (prefers-reduced-motion: reduce) {
    .menu :deep(.el-menu-item),
    .menu-toggle,
    .user {
        transition: none;
    }
}
</style>
