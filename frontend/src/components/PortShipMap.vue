<script setup>
import { computed } from 'vue'

/**
 * 港口与船只示意地图（docs/api.md §8.7）。
 *
 * 不依赖任何地图服务或港口坐标：港口节点按航线关系自动排布，
 * 在途船只按班次进度落在对应航线连线上。它是「调度示意图」，
 * 不表示真实地理坐标；要显示真实位置需要另外维护港口经纬度。
 */
const props = defineProps({
    ports: { type: Array, default: () => [] },
    routes: { type: Array, default: () => [] },
    inTransit: { type: Array, default: () => [] },
    asOf: { type: String, default: '' }
})

const WIDTH = 960
const HEIGHT = 520
const CENTER_X = 470
const CENTER_Y = 240
const RADIUS_X = 320
const RADIUS_Y = 150

// 港口名统一去掉首尾空白再匹配：避免「广州港 」与「广州港」被画成两个近似节点。
function portKey(value) {
    return value == null ? '' : String(value).trim()
}

const portNames = computed(() => {
    const names = []
    const seen = new Set()
    const add = name => {
        const key = portKey(name)
        if (key && !seen.has(key)) {
            seen.add(key)
            names.push(key)
        }
    }
    props.routes.forEach(route => {
        add(route.startPort)
        add(route.endPort)
    })
    props.ports.forEach(group => add(group.port))
    return names
})

const positions = computed(() => {
    const names = portNames.value
    const n = names.length
    const result = {}
    names.forEach((name, index) => {
        if (n === 1) {
            result[name] = { x: CENTER_X, y: CENTER_Y }
            return
        }
        const angle = n === 2
            ? (index === 0 ? Math.PI : 0)
            : -Math.PI / 2 + (index * 2 * Math.PI) / n
        result[name] = {
            x: Math.round(CENTER_X + RADIUS_X * Math.cos(angle)),
            y: Math.round(CENTER_Y + RADIUS_Y * Math.sin(angle))
        }
    })
    return result
})

const groupsByPort = computed(() => {
    const map = {}
    props.ports.forEach(group => {
        map[portKey(group.port)] = group
    })
    return map
})

const edges = computed(() => props.routes
    .map(route => {
        const start = positions.value[portKey(route.startPort)]
        const end = positions.value[portKey(route.endPort)]
        if (!start || !end) return null
        return {
            id: route.id,
            name: route.routeName,
            inactive: route.status === '停运',
            x1: start.x,
            y1: start.y,
            x2: end.x,
            y2: end.y,
            mx: Math.round((start.x + end.x) / 2),
            my: Math.round((start.y + end.y) / 2)
        }
    })
    .filter(Boolean))

const portMarkers = computed(() => {
    const markers = []
    props.ports.forEach(group => {
        const origin = positions.value[portKey(group.port)]
        if (!origin) return
        const ships = [...(group.idleShips || []), ...(group.busyShips || [])]
        const n = ships.length
        ships.forEach((ship, index) => {
            // 围绕港口节点排布：船多时沿圆弧摊开，避免完全重叠
            const angle = n === 1 ? -Math.PI / 2 : -(Math.PI / 2) + ((index - (n - 1) / 2) * Math.PI) / Math.max(n, 4)
            const radius = 46
            markers.push({
                key: `port-ship-${ship.id}`,
                ship,
                x: Math.round(origin.x + radius * Math.cos(angle)),
                y: Math.round(origin.y + radius * Math.sin(angle))
            })
        })
    })
    return markers
})

const transitMarkers = computed(() => props.inTransit
    .map(ship => {
        const route = props.routes.find(item => item.id === ship.routeId)
        if (!route) return null
        const start = positions.value[route.startPort]
        const end = positions.value[route.endPort]
        if (!start || !end) return null
        const progress = Math.max(0, Math.min(100, ship.progressPercent ?? 0)) / 100
        return {
            key: `transit-ship-${ship.id}`,
            ship,
            x: Math.round(start.x + (end.x - start.x) * progress),
            y: Math.round(start.y + (end.y - start.y) * progress)
        }
    })
    .filter(Boolean))

function groupOf(name) {
    return groupsByPort.value[name] || { idleCount: 0, busyShips: [] }
}

function shipTip(ship, prefix = '') {
    const base = prefix || `${ship.shipName}（${ship.shipType || ''}${ship.totalSeats ? ` ${ship.totalSeats} 座` : ''}）`
    if (ship.locationType === 'IN_TRANSIT') {
        return `${base} 在途：${ship.startPort || ''}→${ship.endPort || ''}，进度 ${ship.progressPercent ?? 0}%`
    }
    const status = ship.idle ? '空闲可排班' : `不可用：${ship.busyReason || ship.status}`
    return `${base} @ ${ship.port || '未定位'}，${status}`
}
</script>

<template>
    <div class="port-map">
        <svg :viewBox="`0 0 ${WIDTH} ${HEIGHT}`" role="img" aria-label="港口与船只示意图">
            <defs>
                <linearGradient id="port-map-water" x1="0" y1="0" x2="1" y2="1">
                    <stop offset="0%" stop-color="#EAF6FB" />
                    <stop offset="100%" stop-color="#F7FBFD" />
                </linearGradient>
            </defs>
            <rect x="0" y="0" :width="WIDTH" :height="HEIGHT" rx="16" fill="url(#port-map-water)" />

            <!-- 航线连线 -->
            <g>
                <template v-for="edge in edges" :key="`route-${edge.id}`">
                    <line
                        :x1="edge.x1" :y1="edge.y1" :x2="edge.x2" :y2="edge.y2"
                        stroke="#7BAFC6"
                        :stroke-width="edge.inactive ? 2 : 3"
                        :stroke-dasharray="edge.inactive ? '7 6' : '0'"
                    />
                    <text
                        :x="edge.mx" :y="edge.my - 6"
                        text-anchor="middle" font-size="11" fill="#4B6A7E"
                    >{{ edge.name }}</text>
                </template>
            </g>

            <!-- 港口节点 -->
            <g v-for="name in portNames" :key="`port-${name}`">
                <circle
                    :cx="positions[name].x" :cy="positions[name].y" r="26"
                    fill="#FFFFFF" stroke="#0B6E99" stroke-width="2.5"
                />
                <text
                    :x="positions[name].x" :y="positions[name].y + 5"
                    text-anchor="middle" font-size="12" font-weight="700" fill="#0B6E99"
                >港</text>
                <text
                    :x="positions[name].x" :y="positions[name].y + 46"
                    text-anchor="middle" font-size="12" font-weight="600" fill="#0F172A"
                >{{ name }}</text>
                <g v-if="groupOf(name).idleCount > 0">
                    <circle
                        :cx="positions[name].x + 22" :cy="positions[name].y - 20" r="11"
                        fill="#0F766E"
                    />
                    <text
                        :x="positions[name].x + 22" :y="positions[name].y - 16"
                        text-anchor="middle" font-size="10" font-weight="700" fill="#FFFFFF"
                    >{{ groupOf(name).idleCount }}</text>
                </g>
                <g v-if="groupOf(name).busyShips.length > 0">
                    <circle
                        :cx="positions[name].x - 22" :cy="positions[name].y - 20" r="11"
                        fill="#94A3B8"
                    />
                    <text
                        :x="positions[name].x - 22" :y="positions[name].y - 16"
                        text-anchor="middle" font-size="10" font-weight="700" fill="#FFFFFF"
                    >{{ groupOf(name).busyShips.length }}</text>
                </g>
            </g>

            <!-- 在港船只 -->
            <g v-for="marker in portMarkers" :key="marker.key" :transform="`translate(${marker.x},${marker.y})`">
                <title>{{ shipTip(marker.ship) }}</title>
                <circle
                    r="10"
                    :fill="marker.ship.idle ? '#0F766E' : '#94A3B8'"
                    stroke="#FFFFFF" stroke-width="2"
                />
                <text x="14" y="4" font-size="10" fill="#334155">{{ marker.ship.shipName }}</text>
            </g>

            <!-- 在途船只 -->
            <g v-for="marker in transitMarkers" :key="marker.key" :transform="`translate(${marker.x},${marker.y})`">
                <title>{{ shipTip(marker.ship) }}</title>
                <rect x="-16" y="-10" width="32" height="20" rx="10" fill="#D97706" stroke="#FFFFFF" stroke-width="2" />
                <text y="4" text-anchor="middle" font-size="10" font-weight="700" fill="#FFFFFF">在途</text>
                <text y="-16" text-anchor="middle" font-size="10" fill="#92400E">{{ marker.ship.shipName }}</text>
            </g>

            <text x="18" y="26" font-size="12" fill="#526071">
                数据时间 {{ asOf ? String(asOf).replace('T', ' ') : '加载中' }}
            </text>
        </svg>

        <div class="legend">
            <span><i class="dot idle" /> 空闲可排班</span>
            <span><i class="dot busy" /> 占用 / 非正常</span>
            <span><i class="dot transit" /> 在途</span>
            <span class="hint">示意图：按航线关系自动排布，不是 GPS 定位；真实位置推导口径见接口说明。</span>
        </div>
    </div>
</template>

<style scoped>
.port-map {
    width: 100%;
}

svg {
    display: block;
    width: 100%;
    height: auto;
    border: 1px solid var(--ferry-border);
    border-radius: 12px;
}

.legend {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 16px;
    margin-top: 10px;
    font-size: 13px;
    color: var(--ferry-text-muted);
}

.legend span {
    display: inline-flex;
    align-items: center;
}

.legend .hint {
    color: var(--ferry-text-muted);
    font-size: 12px;
}

.dot {
    display: inline-block;
    width: 10px;
    height: 10px;
    margin-right: 6px;
    border-radius: 50%;
}

.dot.idle {
    background: #0F766E;
}

.dot.busy {
    background: #94A3B8;
}

.dot.transit {
    background: #D97706;
}
</style>
