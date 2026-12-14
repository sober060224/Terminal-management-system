// 售票端视图（代售订单、检票核验、检票记录、个人业绩）同时挂在两个布局下：
// /seller/* 属售票员布局，/admin/* 属管理员布局。
// 视图内部若把跳转目标写死成 /seller/*，管理员点一下就切回售票员侧栏，
// 所以统一用这里的函数按「当前所在布局」取路径。
export const ADMIN_PREFIX = '/admin'
export const SELLER_PREFIX = '/seller'

/** 当前路由属于哪个布局；只有 /admin 开头才算管理端，其余一律按售票端处理。 */
export function layoutPrefix(currentPath) {
    return (currentPath || '').startsWith(ADMIN_PREFIX) ? ADMIN_PREFIX : SELLER_PREFIX
}

/**
 * 把售票端相对路径（如 '/check-ins'）换成当前布局下的完整路径。
 * 管理员在 /admin/check-in 点「查看本班次记录」应去 /admin/check-ins，
 * 售票员在 /seller/check-in 点同一按钮应去 /seller/check-ins。
 */
export function layoutPath(currentPath, suffix) {
    return `${layoutPrefix(currentPath)}${suffix}`
}

/** 管理端没有代售开票页（导航也不提供该入口），F2 直达售票台会切布局，故只在售票端放行。 */
export function canGoSell(currentPath) {
    return layoutPrefix(currentPath) === SELLER_PREFIX
}
