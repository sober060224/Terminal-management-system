<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore, ROLE_NAMES } from '../store/user'
import { navigationFor } from '../navigation'

// 三端共用这套外壳，差别只在菜单和配色：role 由各自的 layout 传进来。
const props = defineProps({
    role: { type: String, required: true }
})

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

const displayName = computed(() =>
    (store.profile && store.profile.name) || (store.profile && store.profile.username) || '访客'
)
</script>

<template>
    <el-container class="layout" :class="'role-' + props.role.toLowerCase()">
        <el-aside v-if="!isMobile" width="210px" class="aside">
            <div class="brand">
                <div class="brand-title">轮渡码头</div>
                <div class="brand-sub">{{ ROLE_NAMES[props.role] }}</div>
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
            size="220px"
            :with-header="false"
            class="nav-drawer no-print"
            :class="'role-' + props.role.toLowerCase()"
        >
            <nav id="mobile-nav-drawer" aria-label="主导航" class="drawer-nav">
                <div class="brand">
                    <div class="brand-title">轮渡码头</div>
                    <div class="brand-sub">{{ ROLE_NAMES[props.role] }}</div>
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
                    <div class="crumb">{{ route.meta.title || '首页' }}</div>
                </div>
                <el-dropdown @command="handleCommand">
                    <span class="user">
                        <span class="user-name">{{ displayName }}</span>
                        <el-tag size="small" type="info">{{ ROLE_NAMES[store.role] }}</el-tag>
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
}

.main-shell {
    min-width: 0;
}

.aside {
    background: var(--ferry-aside-admin);
    color: #fff;
}

.role-passenger .aside {
    background: var(--ferry-aside-passenger);
}

.role-seller .aside {
    background: var(--ferry-aside-seller);
}

.drawer-nav {
    min-height: 100%;
    color: #fff;
    background: var(--ferry-aside-admin);
}

:global(.nav-drawer .el-drawer__body) {
    padding: 0;
}

:global(.nav-drawer.role-passenger .drawer-nav) {
    background: var(--ferry-aside-passenger);
}

:global(.nav-drawer.role-seller .drawer-nav) {
    background: var(--ferry-aside-seller);
}

.brand {
    padding: 18px 16px;
    border-bottom: 1px solid rgba(255, 255, 255, 0.08);
}

.brand-title {
    font-size: 16px;
    font-weight: 600;
}

.brand-sub {
    font-size: 12px;
    opacity: 0.6;
}

.menu {
    border-right: none;
}

.header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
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
    border: 1px solid var(--ferry-border-light);
    border-radius: var(--ferry-radius-sm);
    background: var(--ferry-bg-surface);
    color: var(--ferry-text-primary);
    cursor: pointer;
    flex-shrink: 0;
}

.crumb {
    font-size: 15px;
    font-weight: 500;
    color: var(--ferry-text-primary);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
}

.user {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    cursor: pointer;
    color: var(--ferry-text-primary);
    white-space: nowrap;
}

.user-name {
    max-width: 110px;
    overflow: hidden;
    text-overflow: ellipsis;
}

.main {
    background: var(--ferry-bg-page);
    min-width: 0;
}

@media (max-width: 768px) {
    .header {
        padding: 0 12px;
    }

    .main {
        padding: 12px;
    }

    .user-name {
        max-width: 76px;
    }
}
</style>
