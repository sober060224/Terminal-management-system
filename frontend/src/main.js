import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import {
    ArrowDown,
    Avatar,
    Calendar,
    CircleCheck,
    CirclePlus,
    Compass,
    DataAnalysis,
    Document,
    Guide,
    List,
    Location,
    Menu,
    Money,
    Ship,
    Tickets,
    TrendCharts,
    UserFilled
} from '@element-plus/icons-vue'
import App from './App.vue'
import router from './router'
import './styles/main.css'

const app = createApp(App)

// 图标按实测白名单注册（navigation.js 的 15 个菜单图标 + LayoutShell.vue 的 ArrowDown / Menu），
// 保留动态字符串 <component :is="m.icon"/> 渲染能力，避免把未使用的图标打进入口包。
const REGISTERED_ICONS = {
    ArrowDown,
    Avatar,
    Calendar,
    CircleCheck,
    CirclePlus,
    Compass,
    DataAnalysis,
    Document,
    Guide,
    List,
    Location,
    Menu,
    Money,
    Ship,
    Tickets,
    TrendCharts,
    UserFilled
}
for (const [name, comp] of Object.entries(REGISTERED_ICONS)) {
    app.component(name, comp)
}

// pinia 必须先于 router 安装：路由守卫里会用 useUserStore()
app.use(createPinia())
    .use(router)
    .use(ElementPlus, { locale: zhCn })
    .mount('#app')
