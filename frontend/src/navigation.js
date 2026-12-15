const MENU_ITEMS = [
    { path: '/admin/users', title: '用户管理', icon: 'UserFilled', roles: ['ADMIN'] },
    { path: '/admin/routes', title: '航线管理', icon: 'Guide', roles: ['ADMIN'] },
    { path: '/admin/ships', title: '船舶管理', icon: 'Ship', roles: ['ADMIN'] },
    { path: '/admin/schedules', title: '班次管理', icon: 'Calendar', roles: ['ADMIN'] },
    { path: '/admin/ports', title: '港口空闲船只', icon: 'Location', roles: ['ADMIN'] },
    { path: '/admin/route-fares', title: '票价标准', icon: 'Money', roles: ['ADMIN'] },
    { path: '/admin/orders', title: '全部订单', icon: 'List', roles: ['ADMIN'] },
    { path: '/admin/reports', title: '统计报表', icon: 'DataAnalysis', roles: ['ADMIN'] },
    { path: '/admin/agent-orders', title: '代售订单', icon: 'Document', roles: ['ADMIN'] },
    { path: '/admin/check-in', title: '检票核验', icon: 'CircleCheck', roles: ['ADMIN'] },
    { path: '/admin/check-ins', title: '检票记录', icon: 'Tickets', roles: ['ADMIN'] },
    { path: '/admin/performance', title: '个人业绩', icon: 'TrendCharts', roles: ['ADMIN'] },
    { path: '/seller/sell', title: '代售开票', icon: 'CirclePlus', roles: ['SELLER'] },
    { path: '/seller/orders', title: '代售订单', icon: 'Document', roles: ['SELLER'] },
    { path: '/seller/check-in', title: '检票核验', icon: 'CircleCheck', roles: ['SELLER'] },
    { path: '/seller/check-ins', title: '检票记录', icon: 'Tickets', roles: ['SELLER'] },
    { path: '/seller/performance', title: '个人业绩', icon: 'TrendCharts', roles: ['SELLER'] },
    { path: '/seller/ports', title: '航线态势', icon: 'Location', roles: ['SELLER'] },
    // 管理员已有 /admin/schedules 查看班次，不再走乘客端首页
    { path: '/', title: '查询班次', icon: 'Compass', roles: ['PASSENGER'] },
    { path: '/my-orders', title: '我的船票', icon: 'Document', roles: ['PASSENGER'] },
    { path: '/ports', title: '航线地图', icon: 'Location', roles: ['PASSENGER'] },
    // 常用乘客是辅助入口，排在各角色主业务入口之后
    { path: '/seller/presets', title: '常用乘客', icon: 'Avatar', roles: ['SELLER'] },
    { path: '/presets', title: '常用乘客', icon: 'Avatar', roles: ['PASSENGER'] },
    { path: '/admin/presets', title: '常用乘客', icon: 'Avatar', roles: ['ADMIN'] }
]

const ROLE_KEYS = ['ADMIN', 'SELLER', 'PASSENGER']

// 菜单的唯一配置源。新增模块时只追加已经存在的真实路由，不在这里造占位入口。
export const NAVIGATION = Object.freeze(
    Object.fromEntries(ROLE_KEYS.map(role => [
        role,
        MENU_ITEMS.filter(item => item.roles.includes(role))
    ]))
)

export function navigationFor(role) {
    return Object.prototype.hasOwnProperty.call(NAVIGATION, role) ? NAVIGATION[role] : []
}
