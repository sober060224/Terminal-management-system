<script setup>
import OrderList from '../../components/OrderList.vue'
import { orderApi } from '../../api'
import { orderActions } from '../../api/orderActions'

// 乘客端：列单走订单接口，退票/改签是票级接口，差异都收在 orderActions 里。
const passengerActions = orderActions('passenger')
</script>

<template>
    <OrderList title="我的船票" :api="passengerActions" :detail-loader="orderApi.detail" />
</template>
