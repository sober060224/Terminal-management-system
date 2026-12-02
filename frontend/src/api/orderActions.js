import { orderApi, sellerOrderApi, ticketApi } from './index'

// 订单组件只认这张方法表：list / pay / cancel / refund / rebook。
// 端点差异（乘客走订单级 + 票级接口，窗口与后台共用一个台账接口）只在这里出现一次，
// 视图直接拿结果，不再各自手拼对象——拼漏一个方法，按钮就点成 undefined。

const SELLER_ACTIONS = Object.freeze({
    list: sellerOrderApi.list,
    pay: sellerOrderApi.pay,
    cancel: sellerOrderApi.cancel,
    refund: sellerOrderApi.refund,
    rebook: sellerOrderApi.rebook
})

const ACTIONS = Object.freeze({
    passenger: Object.freeze({
        list: orderApi.mine,
        pay: orderApi.pay,
        cancel: orderApi.cancel,
        refund: ticketApi.refund,
        rebook: ticketApi.rebook
    }),
    seller: SELLER_ACTIONS,
    // /api/seller/** 本来就是 ADMIN+SELLER 共用，两者只差后端按角色决定的列表范围
    admin: SELLER_ACTIONS
})

export function orderActions(actor) {
    if (!Object.prototype.hasOwnProperty.call(ACTIONS, actor)) {
        throw new Error('未知的订单操作角色：' + actor)
    }
    return ACTIONS[actor]
}
