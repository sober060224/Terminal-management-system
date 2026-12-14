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
                    viewBox="0 0 48 48"
                    xmlns="http://www.w3.org/2000/svg"
                    aria-hidden="true"
                >
                    <rect x="2" y="2" width="44" height="44" rx="13" fill="rgba(255,255,255,0.12)" stroke="rgba(255,255,255,0.28)"/>
                    <path d="M8 27h32l-8 10H16z" fill="#E6F4FA"/>
                    <path d="M14 18h18l5 9H11z" fill="#FFFFFF"/>
                    <path d="M20 11h4v7h-4zM26 9h4v9h-4z" fill="#7DD3FC"/>
                    <path d="M7 39c4-2 7-2 11 0s7 2 11 0 7-2 12 0" fill="none" stroke="#7DD3FC" stroke-width="2" stroke-linecap="round"/>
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
                text-color="#dbe4f0"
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
                        viewBox="0 0 48 48"
                        xmlns="http://www.w3.org/2000/svg"
                        aria-hidden="true"
                    >
                        <rect x="2" y="2" width="44" height="44" rx="13" fill="rgba(255,255,255,0.12)" stroke="rgba(255,255,255,0.28)"/>
                        <path d="M8 27h32l-8 10H16z" fill="#E6F4FA"/>
                        <path d="M14 18h18l5 9H11z" fill="#FFFFFF"/>
                        <path d="M20 11h4v7h-4zM26 9h4v9h-4z" fill="#7DD3FC"/>
                        <path d="M7 39c4-2 7-2 11 0s7 2 11 0 7-2 12 0" fill="none" stroke="#7DD3FC" stroke-width="2" stroke-linecap="round"/>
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
                    text-color="#dbe4f0"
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
                            <el-dropdown-item command="profile">个人中心</el-dropdown-item>
                            <el-dropdown-item command="logout">退出登录</el-dropdown-item>
                        </el-dropdown-menu>
                    </template>
                </el-dropdown>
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
    width: 40px;
    height: 40px;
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
    display: inline-flex;
    align-items: center;
    min-height: 20px;
    padding: 2px 8px;
    border: 1px solid rgba(125, 211, 252, 0.24);
    border-radius: 999px;
    background: rgba(125, 211, 252, 0.14);
    color: #E0F2FE;
    font-size: 11px;
    font-weight: 600;
    line-height: 1.2;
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
    color: rgba(255, 255, 255, 0.78);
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
    background-color: rgba(125, 211, 252, 0.18);
    background-image: linear-gradient(90deg, rgba(125, 211, 252, 0.22), rgba(125, 211, 252, 0.08));
    color: #FFFFFF;
    font-weight: 700;
    box-shadow: inset 3px 0 0 #7DD3FC;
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
    min-height: 24px;
    padding: 3px 9px;
    border-radius: 999px;
    background: var(--ferry-primary-soft);
    color: var(--ferry-primary);
    font-size: 12px;
    font-weight: 700;
    line-height: 1.2;
}

.crumb-divider {
    flex-shrink: 0;
    color: #A5B7C3;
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
    padding: 4px 10px 4px 4px;
    border: 1px solid #D5E6EF;
    border-radius: 999px;
    background: #F1F8FB;
    cursor: pointer;
    color: var(--ferry-text-primary);
    white-space: nowrap;
    transition: background-color 0.18s ease, border-color 0.18s ease;
}

.user:hover {
    border-color: #9EC8DA;
    background: var(--ferry-primary-soft);
}

.user-avatar {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 30px;
    height: 30px;
    flex-shrink: 0;
    border-radius: 50%;
    background: var(--ferry-primary);
    color: #FFFFFF;
    font-size: 13px;
    font-weight: 700;
    line-height: 1;
    box-shadow: 0 2px 6px rgba(var(--ferry-primary-rgb), 0.22);
}

.user-name {
    max-width: 120px;
    color: var(--ferry-text-primary);
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
}

.user-role-tag {
    height: 22px;
    padding: 0 8px;
    border-color: #C7E1EC;
    border-radius: 999px;
    background-color: var(--ferry-primary-soft);
    color: var(--ferry-primary);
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
        padding: 3px 7px 3px 3px;
    }

    .user-avatar {
        width: 28px;
        height: 28px;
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
