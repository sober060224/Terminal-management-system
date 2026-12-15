import request from './request'

export const authApi = {
    // 前端首屏调一次，后端会种下 XSRF-TOKEN Cookie
    csrf: () => request.get('/auth/csrf'),
    register: (data) => request.post('/auth/register', data),
    login: (data) => request.post('/auth/login', data),
    current: () => request.get('/auth/current'),
    logout: () => request.post('/auth/logout'),
    updateProfile: (data) => request.patch('/auth/me', data),
    changePassword: (data) => request.put('/auth/password', data)
}

export const adminUserApi = {
    list: (params) => request.get('/admin/users', { params }),
    create: (data) => request.post('/admin/users', data),
    update: (id, data) => request.patch(`/admin/users/${id}`, data),
    resetPassword: (id, data) => request.put(`/admin/users/${id}/password`, data),
    changeStatus: (id, data) => request.patch(`/admin/users/${id}/status`, data)
}

export const scheduleApi = {
    list: ({ signal } = {}) => request.get('/schedules', { signal }),
    detail: (id, { signal } = {}) => request.get(`/schedules/${id}`, { signal }),
    seats: (id, { signal } = {}) => request.get(`/schedules/${id}/seats`, { signal })
}

export const orderApi = {
    // 分页 + 状态筛选都走 query，后端 PageView 返回 { total, page, size, items }
    mine: (params) => request.get('/orders/mine', { params }),
    detail: (id, { signal } = {}) => request.get(`/orders/${id}`, { signal }),
    create: (data) => request.post('/orders', data),
    pay: (id) => request.post(`/orders/${id}/pay`),
    cancel: (id) => request.post(`/orders/${id}/cancel`)
}

export const ticketApi = {
    refund: (id, reason) => request.post(`/tickets/${id}/refund`, { reason }),
    rebook: (id, data) => request.post(`/tickets/${id}/rebook`, data)
}

// 模块二：航线 / 船舶 / 班次管理（docs/api.md §8.2–§8.4）
// 列表接口统一是 PageResult：res.data.items / total / page / size（page 从 1 开始，size 默认 10）。
export const adminRouteApi = {
    list: (params, { signal } = {}) => request.get('/admin/routes', { params, signal }),
    detail: (id, { signal } = {}) => request.get(`/admin/routes/${id}`, { signal }),
    create: (data) => request.post('/admin/routes', data),
    update: (id, data) => request.put(`/admin/routes/${id}`, data),
    remove: (id) => request.delete(`/admin/routes/${id}`)
}

export const adminShipApi = {
    list: (params, { signal } = {}) => request.get('/admin/ships', { params, signal }),
    detail: (id) => request.get(`/admin/ships/${id}`),
    create: (data) => request.post('/admin/ships', data),
    update: (id, data) => request.put(`/admin/ships/${id}`, data),
    remove: (id) => request.delete(`/admin/ships/${id}`)
}

// 港口空闲船只与三端实时航线态势图（docs/api.md §8.7）
export const adminPortApi = {
    idleShips: (params, { signal } = {}) => request.get('/admin/ports/idle-ships', { params, signal })
}

export const sellerPortApi = {
    liveMap: (params, { signal } = {}) => request.get('/seller/ports/map', { params, signal })
}

export const portApi = {
    liveMap: (params, { signal } = {}) => request.get('/ports/map', { params, signal })
}

// 航线票价标准（docs/api.md §8.8）：基础价 + 航程附加费，只做排班默认价
export const adminRouteFareApi = {
    list: (params, { signal } = {}) => request.get('/admin/route-fares', { params, signal }),
    lookup: (routeId, { signal } = {}) => request.get(`/admin/route-fares/${routeId}`, { signal }),
    save: (routeId, data) => request.put(`/admin/route-fares/${routeId}`, data),
    remove: (routeId) => request.delete(`/admin/route-fares/${routeId}`)
}

export const adminScheduleApi = {
    list: (params, { signal } = {}) => request.get('/admin/schedules', { params, signal }),
    detail: (id) => request.get(`/admin/schedules/${id}`),
    create: (data) => request.post('/admin/schedules', data),
    update: (id, data) => request.put(`/admin/schedules/${id}`, data),
    // 批量生成是 POST /admin/schedules/batch，不是 /admin/schedules/{id} 下的动作
    batchCreate: (data) => request.post('/admin/schedules/batch', data),
    publish: (id) => request.post(`/admin/schedules/${id}/publish`),
    cancel: (id) => request.post(`/admin/schedules/${id}/cancel`),
    // 逻辑删除：有未完成订单时后端返回 409，需先取消班次
    remove: (id) => request.delete(`/admin/schedules/${id}`)
}

export const sellerOrderApi = {
    list: (params) => request.get('/seller/orders', { params }),
    create: (data) => request.post('/seller/orders', data),
    pay: (id) => request.post(`/seller/orders/${id}/pay`),
    cancel: (id) => request.post(`/seller/orders/${id}/cancel`),
    refund: (ticketId, reason) => request.post(`/seller/orders/tickets/${ticketId}/refund`, { reason }),
    rebook: (ticketId, data) => request.post(`/seller/orders/tickets/${ticketId}/rebook`, data)
}

// 模块四：检票乘船管理（PR #38 冻结契约：/api/seller/check-ins/**）
export const sellerCheckInApi = {
    schedules: (params) => request.get('/seller/check-ins/schedules', { params }),
    preview: (params) => request.get('/seller/check-ins/preview', { params }),
    submit: (data) => request.post('/seller/check-ins', data),
    records: (params) => request.get('/seller/check-ins', { params }),
    summary: (scheduleId) => request.get('/seller/check-ins/summary', { params: { scheduleId } })
}

// 模块五：统计报表与个人业绩（PR #47 冻结契约：docs/api.md 第 12 节）
export const adminReportApi = {
    overview: (params) => request.get('/admin/reports/overview', { params }),
    sales: (params) => request.get('/admin/reports/sales', { params }),
    occupancy: (params) => request.get('/admin/reports/occupancy', { params }),
    revenue: (params) => request.get('/admin/reports/revenue', { params }),
    sellers: (params) => request.get('/admin/reports/sellers', { params }),
    exportCsv: (params) => request.get('/admin/reports/export', { params, responseType: 'blob' })
}

export const sellerPerformanceApi = {
    mine: (params) => request.get('/seller/performance', { params })
}
