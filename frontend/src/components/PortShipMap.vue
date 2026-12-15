<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { formatDateTime, formatMoney, formatRouteTitle } from '../utils/format'

/**
 * 珠江口港口与航线实时态势示意图（docs/api.md §8.7）。
 *
 * 纯离线矢量海图（无第三方地图服务或外链依赖）：
 * - 对珠江口常见港口按真实相对方位锚定，自定义港口自动防重叠排布；
 * - 同起止港多条/往返航线自动错位曲线并带航向箭头；
 * - 在途船只按进度钳制在港口外沿航道区间内，带航向船体图标、进度胶囊与防撞偏移；
 * - 支持点击任意在途船、在泊船或港口查看实时状态与角色专属操作。
 */
const props = defineProps({
    mode: {
        type: String,
        default: 'ADMIN',
        validator: (value) => ['ADMIN', 'SELLER', 'PASSENGER'].includes(value)
    },
    ports: { type: Array, default: () => [] },
    routes: { type: Array, default: () => [] },
    inTransit: { type: Array, default: () => [] },
    asOf: { type: String, default: '' },
    selectedPort: { type: String, default: '' },
    showSuspended: { type: Boolean, default: false }
})

const emit = defineEmits(['select-port', 'action', 'need-sync'])

const WIDTH = 1000
const HEIGHT = 560
const PORT_RADIUS = 24
const LANE_GAP = 10
const CENTER_X = 500
const CENTER_Y = 290

// 珠江口已知港口地理相对方位锚点（非 GPS 坐标，仅表达珠江口真实东西南北格局，拉开深港/广港航道）
const KNOWN_PORT_ANCHORS = [
    { keyword: '广州', x: 330, y: 108 },
    { keyword: '南沙', x: 406, y: 198 },
    { keyword: '东莞', x: 540, y: 148 },
    { keyword: '中山', x: 258, y: 250 },
    { keyword: '深圳', x: 710, y: 246 },
    { keyword: '蛇口', x: 646, y: 286 },
    { keyword: '珠海', x: 304, y: 376 },
    { keyword: '澳门', x: 222, y: 466 },
    { keyword: '香港', x: 784, y: 434 }
]

const FALLBACK_SLOTS = [
    { x: 164, y: 146 },
    { x: 836, y: 148 },
    { x: 148, y: 318 },
    { x: 856, y: 286 },
    { x: 498, y: 478 },
    { x: 648, y: 110 },
    { x: 152, y: 468 },
    { x: 844, y: 474 }
]

const selection = ref(null) // { kind: 'transit' | 'port' | 'docked', id, port, data }
const serverOffsetMs = ref(0)
const liveNowMs = ref(Date.now())
let clockTimer = null
let lastSyncEmitMs = 0

function syncClockFromAsOf(asOfValue) {
    const parsed = parseLocalTs(asOfValue)
    if (parsed !== null) {
        serverOffsetMs.value = parsed - Date.now()
        liveNowMs.value = parsed
    } else {
        serverOffsetMs.value = 0
        liveNowMs.value = Date.now()
    }
}

function formatTs(ts) {
    const d = new Date(ts)
    const p = (n) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}

function checkBoundarySync(nowTs) {
    if (nowTs - lastSyncEmitMs < 5000) return
    const arrived = (props.inTransit || []).some(ship => {
        const arr = parseLocalTs(ship.arriveTime)
        return arr !== null && nowTs >= arr
    })
    const departed = (props.ports || []).some(group =>
        (group.upcomingSchedules || []).some(sc => {
            const dep = parseLocalTs(sc.departTime)
            return dep !== null && nowTs >= dep
        })
    )
    if (arrived || departed) {
        lastSyncEmitMs = nowTs
        emit('need-sync')
    }
}

watch(() => props.asOf, (val) => syncClockFromAsOf(val), { immediate: true })

onMounted(() => {
    clockTimer = setInterval(() => {
        const nowTs = Date.now() + serverOffsetMs.value
        liveNowMs.value = nowTs
        checkBoundarySync(nowTs)
    }, 1000)
})

onBeforeUnmount(() => {
    if (clockTimer) {
        clearInterval(clockTimer)
        clockTimer = null
    }
})

watch(() => [props.ports, props.inTransit, props.routes], () => {
    if (!selection.value) return
    if (selection.value.kind === 'transit') {
        const hit = props.inTransit.find(s => transitKey(s) === selection.value.id)
        if (hit) {
            selection.value = { kind: 'transit', id: selection.value.id, data: hit }
        } else {
            selection.value = null
        }
    } else if (selection.value.kind === 'port') {
        if (!portNames.value.includes(selection.value.port)) {
            selection.value = null
        }
    } else if (selection.value.kind === 'docked') {
        const group = (props.ports || []).find(g => g.port === selection.value.port)
        const list = group
            ? (props.mode === 'ADMIN'
                ? [...(group.idleShips || []), ...(group.busyShips || [])]
                : (group.dockedShips || []))
            : []
        const hit = list.find(s => (s.id ?? s.shipId) === (selection.value.data?.id ?? selection.value.data?.shipId))
        if (hit) {
            selection.value = { ...selection.value, data: hit }
        } else {
            selection.value = null
        }
    }
})

function transitKey(ship) {
    return `${ship.scheduleId ?? ''}-${ship.shipId ?? ship.id ?? ship.shipName}`
}

function formatAsOf(value) {
    if (!value) return '加载中'
    const text = String(value).replace('T', ' ')
    const dot = text.indexOf('.')
    return dot > 0 ? text.slice(0, dot) : text
}

function parseLocalTs(value) {
    if (!value) return null
    const text = String(value).replace('T', ' ')
    const m = /^(\d{4})-(\d{2})-(\d{2}) (\d{2}):(\d{2})(?::(\d{2}))?/.exec(text)
    if (!m) return null
    return new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3]), Number(m[4]), Number(m[5]), Number(m[6] || 0)).getTime()
}

function liveProgressPercent(ship) {
    const dep = parseLocalTs(ship?.departTime)
    const arr = parseLocalTs(ship?.arriveTime)
    if (dep !== null && arr !== null && arr > dep) {
        const pct = Math.round(((liveNowMs.value - dep) * 100) / (arr - dep))
        return Math.max(0, Math.min(100, pct))
    }
    return Math.max(0, Math.min(100, Number(ship?.progressPercent ?? 0)))
}

function remainingMinutes(arriveTime) {
    const arriveMs = parseLocalTs(arriveTime)
    if (arriveMs === null) return null
    const diff = Math.max(0, Math.round((arriveMs - liveNowMs.value) / 60000))
    return diff
}

function formatRemaining(arriveTime) {
    const mins = remainingMinutes(arriveTime)
    if (mins === null) return '—'
    if (mins === 0) return '即将靠港'
    if (mins < 60) return `约 ${mins} 分钟`
    const h = Math.floor(mins / 60)
    const m = mins % 60
    return m > 0 ? `约 ${h} 小时 ${m} 分` : `约 ${h} 小时`
}

const visibleRoutes = computed(() => {
    const list = props.routes || []
    if (props.mode !== 'ADMIN') {
        return list.filter(r => r.status !== '停运')
    }
    if (props.showSuspended) return list
    const active = list.filter(r => r.status !== '停运')
    return active.length > 0 ? active : list
})

const suspendedCount = computed(() =>
    (props.routes || []).filter(r => r.status === '停运').length
)

const groupsByPort = computed(() => {
    const map = {}
    ;(props.ports || []).forEach(group => {
        if (group && group.port) {
            map[group.port] = group
        }
    })
    return map
})

const portNames = computed(() => {
    const names = []
    const seen = new Set()
    const add = (name) => {
        if (name && !seen.has(name)) {
            seen.add(name)
            names.push(name)
        }
    }
    visibleRoutes.value.forEach(route => {
        add(route.startPort)
        add(route.endPort)
    })
    ;(props.ports || []).forEach(group => add(group.port))
    ;(props.inTransit || []).forEach(ship => {
        add(ship.startPort)
        add(ship.endPort)
    })
    return names
})

const positions = computed(() => {
    const result = {}
    const used = []
    const isFarEnough = (x, y) => used.every(p => Math.hypot(p.x - x, p.y - y) >= 105)

    const unmatched = []
    portNames.value.forEach(name => {
        const anchor = KNOWN_PORT_ANCHORS.find(a => name.includes(a.keyword))
        if (anchor && isFarEnough(anchor.x, anchor.y)) {
            result[name] = { x: anchor.x, y: anchor.y }
            used.push({ x: anchor.x, y: anchor.y })
        } else {
            unmatched.push(name)
        }
    })

    let slotIdx = 0
    unmatched.forEach((name, idx) => {
        let placed = null
        while (slotIdx < FALLBACK_SLOTS.length) {
            const candidate = FALLBACK_SLOTS[slotIdx++]
            if (isFarEnough(candidate.x, candidate.y)) {
                placed = candidate
                break
            }
        }
        if (!placed) {
            const angle = -Math.PI / 2 + (idx * 2 * Math.PI) / Math.max(unmatched.length, 3)
            placed = {
                x: Math.round(CENTER_X + 340 * Math.cos(angle)),
                y: Math.round(CENTER_Y + 185 * Math.sin(angle))
            }
        }
        result[name] = placed
        used.push(placed)
    })
    return result
})

function pairKey(a, b) {
    return a < b ? `${a}||${b}` : `${b}||${a}`
}

function quadPoint(p0, p1, p2, t) {
    const u = 1 - t
    return {
        x: u * u * p0.x + 2 * u * t * p1.x + t * t * p2.x,
        y: u * u * p0.y + 2 * u * t * p1.y + t * t * p2.y
    }
}

function quadTangent(p0, p1, p2, t) {
    return {
        dx: 2 * (1 - t) * (p1.x - p0.x) + 2 * t * (p2.x - p1.x),
        dy: 2 * (1 - t) * (p1.y - p0.y) + 2 * t * (p2.y - p1.y)
    }
}

const edges = computed(() => {
    const grouped = new Map()
    visibleRoutes.value.forEach(route => {
        const start = positions.value[route.startPort]
        const end = positions.value[route.endPort]
        if (!start || !end) return
        const key = pairKey(route.startPort, route.endPort)
        if (!grouped.has(key)) grouped.set(key, [])
        grouped.get(key).push(route)
    })

    const list = []
    grouped.forEach(group => {
        const count = group.length
        group.forEach((route, idx) => {
            const start = positions.value[route.startPort]
            const end = positions.value[route.endPort]
            const dx = end.x - start.x
            const dy = end.y - start.y
            const dist = Math.hypot(dx, dy) || 1
            const ux = dx / dist
            const uy = dy / dist
            // 统一法向量（按无序港口对定向，避免往返航线向同一侧弯曲重叠）
            const canonicalForward = route.startPort < route.endPort
            const nx = canonicalForward ? -uy : uy
            const ny = canonicalForward ? ux : -ux

            const trim = Math.min(PORT_RADIUS + LANE_GAP, dist * 0.25)
            const p0 = { x: start.x + ux * trim, y: start.y + uy * trim }
            const p2 = { x: end.x - ux * trim, y: end.y - uy * trim }

            let offset
            if (count === 1) {
                offset = 18
            } else {
                const spread = 34
                offset = (idx - (count - 1) / 2) * spread
                if (Math.abs(offset) < 12) offset = idx % 2 === 0 ? 18 : -18
            }

            const p1 = {
                x: (p0.x + p2.x) / 2 + nx * offset,
                y: (p0.y + p2.y) / 2 + ny * offset
            }
            const mid = quadPoint(p0, p1, p2, 0.5)
            const tan = quadTangent(p0, p1, p2, 0.5)
            const angle = (Math.atan2(tan.dy, tan.dx) * 180) / Math.PI
            const arrowPos = quadPoint(p0, p1, p2, 0.52)

            const dimmed = Boolean(
                props.selectedPort &&
                route.startPort !== props.selectedPort &&
                route.endPort !== props.selectedPort
            )

            // 航线名胶囊放在曲线外侧偏移，避免撞到中段在途船
            const labelOffset = offset >= 0 ? 16 : -16
            const lx = Math.round(mid.x + nx * labelOffset)
            const ly = Math.round(mid.y + ny * labelOffset)

            list.push({
                id: route.id,
                route,
                name: formatRouteTitle(route.startPort, route.endPort, route.routeName),
                inactive: route.status === '停运',
                dimmed,
                p0,
                p1,
                p2,
                nx,
                ny,
                path: `M ${p0.x.toFixed(1)} ${p0.y.toFixed(1)} Q ${p1.x.toFixed(1)} ${p1.y.toFixed(1)} ${p2.x.toFixed(1)} ${p2.y.toFixed(1)}`,
                arrowX: arrowPos.x,
                arrowY: arrowPos.y,
                arrowAngle: angle,
                lx,
                ly
            })
        })
    })
    return list
})

const edgeByRouteId = computed(() => {
    const map = new Map()
    edges.value.forEach(edge => map.set(edge.id, edge))
    return map
})

const portMarkers = computed(() => {
    const markers = []
    ;(props.ports || []).forEach(group => {
        const origin = positions.value[group.port]
        if (!origin) return
        if (props.selectedPort && props.selectedPort !== group.port) return

        const ships = props.mode === 'ADMIN'
            ? [...(group.idleShips || []), ...(group.busyShips || [])]
            : (group.dockedShips || []).map(s => ({
                ...s,
                id: s.shipId,
                idle: true,
                status: '正常',
                port: group.port
            }))

        const n = ships.length
        if (!n) return
        // 沿背离海湾中心的方向向外扇形排布，减少遮挡航道
        const baseAngle = Math.atan2(origin.y - CENTER_Y, origin.x - CENTER_X)
        const radius = 44
        ships.forEach((ship, index) => {
            const spread = n === 1 ? 0 : (index - (n - 1) / 2) * (Math.PI / Math.max(n + 1, 4))
            const angle = baseAngle + spread
            const rawX = Math.round(origin.x + radius * Math.cos(angle))
            const rawY = Math.round(origin.y + radius * Math.sin(angle))
            const x = Math.max(40, Math.min(WIDTH - 40, rawX))
            const y = Math.max(58, Math.min(HEIGHT - 36, rawY))
            const alignRight = x < origin.x - 4 || x > WIDTH - 120
            markers.push({
                key: `port-ship-${group.port}-${ship.id ?? ship.shipId ?? index}`,
                port: group.port,
                ship,
                x,
                y,
                textAnchor: alignRight ? 'end' : 'start',
                textX: alignRight ? -13 : 13
            })
        })
    })
    return markers
})

const transitMarkers = computed(() => {
    const byRoute = new Map()
    const rawList = (props.inTransit || [])
        .map(ship => {
            const edge = edgeByRouteId.value.get(ship.routeId)
            let p0, p1, p2, nx, ny
            if (edge) {
                ({ p0, p1, p2, nx, ny } = edge)
            } else {
                const start = positions.value[ship.startPort]
                const end = positions.value[ship.endPort]
                if (!start || !end) return null
                const dx = end.x - start.x
                const dy = end.y - start.y
                const dist = Math.hypot(dx, dy) || 1
                const trim = Math.min(PORT_RADIUS + LANE_GAP, dist * 0.25)
                p0 = { x: start.x + (dx / dist) * trim, y: start.y + (dy / dist) * trim }
                p2 = { x: end.x - (dx / dist) * trim, y: end.y - (dy / dist) * trim }
                nx = -dy / dist
                ny = dx / dist
                p1 = { x: (p0.x + p2.x) / 2, y: (p0.y + p2.y) / 2 }
            }
            const pct = liveProgressPercent(ship)
            // 严格钳制在 [0.16, 0.84]，杜绝 0% 或 100% 船只压到港口圆圈
            const t = 0.16 + 0.68 * (pct / 100)
            const item = { ship, pct, t, p0, p1, p2, nx, ny }
            const rKey = ship.routeId ?? `${ship.startPort}-${ship.endPort}`
            if (!byRoute.has(rKey)) byRoute.set(rKey, [])
            byRoute.get(rKey).push(item)
            return item
        })
        .filter(Boolean)

    // 同航线多船接近时沿法向错开标签与船位
    const markers = []
    byRoute.forEach(group => {
        group.sort((a, b) => a.t - b.t)
        group.forEach((item, idx) => {
            let perpShift = 0
            if (idx > 0 && Math.abs(item.t - group[idx - 1].t) < 0.18) {
                perpShift = idx % 2 === 1 ? -22 : 22
            }
            const pt = quadPoint(item.p0, item.p1, item.p2, item.t)
            const tan = quadTangent(item.p0, item.p1, item.p2, item.t)
            const angle = (Math.atan2(tan.dy, tan.dx) * 180) / Math.PI
            const x = Math.max(54, Math.min(WIDTH - 54, Math.round(pt.x + item.nx * perpShift)))
            const y = Math.max(66, Math.min(HEIGHT - 44, Math.round(pt.y + item.ny * perpShift)))
            const labelAbove = idx % 2 === 0 && y > 96
            const key = transitKey(item.ship)
            const dimmed = Boolean(
                props.selectedPort &&
                item.ship.startPort !== props.selectedPort &&
                item.ship.endPort !== props.selectedPort
            )
            markers.push({
                key,
                ship: item.ship,
                pct: item.pct,
                x,
                y,
                angle,
                labelY: labelAbove ? -20 : 28,
                dimmed
            })
        })
    })
    return markers
})

function isPortDimmed(name) {
    return Boolean(props.selectedPort && props.selectedPort !== name)
}

function groupOf(name) {
    return groupsByPort.value[name] || null
}

function portPrimaryBadge(name) {
    const group = groupOf(name)
    if (!group) return 0
    return props.mode === 'ADMIN' ? (group.idleCount || 0) : (group.dockedCount || 0)
}

function portSecondaryBadge(name) {
    const group = groupOf(name)
    if (!group) return 0
    return props.mode === 'ADMIN'
        ? (group.busyShips ? group.busyShips.length : 0)
        : (group.upcomingCount || 0)
}

function selectTransit(ship) {
    selection.value = { kind: 'transit', id: transitKey(ship), data: ship }
}

function selectPort(name) {
    selection.value = { kind: 'port', port: name }
    emit('select-port', name)
}

function selectDocked(ship, port) {
    selection.value = { kind: 'docked', id: `${port}-${ship.id ?? ship.shipId}`, port, data: ship }
}

function clearSelection() {
    selection.value = null
}

const selectedPortGroup = computed(() => {
    if (!selection.value || selection.value.kind !== 'port') return null
    return groupOf(selection.value.port)
})

function shipTip(ship) {
    const base = `${ship.shipName}（${ship.shipType || ''}${ship.totalSeats ? ` ${ship.totalSeats} 座` : ''}）`
    if (ship.locationType === 'IN_TRANSIT' || ship.progressPercent !== undefined && ship.progressPercent !== null) {
        return `${base} 在途：${ship.startPort || ''} → ${ship.endPort || ''}，进度 ${ship.progressPercent ?? 0}%，预计到达 ${formatDateTime(ship.arriveTime)}`
    }
    const status = ship.idle === false ? `不可用：${ship.busyReason || ship.status}` : '停泊正常'
    return `${base} @ ${ship.port || '未定位'}，${status}`
}
</script>

<template>
    <div class="port-map">
        <div class="map-canvas-wrap">
            <svg :viewBox="`0 0 ${WIDTH} ${HEIGHT}`" role="img" aria-label="珠江口港口与航线实时态势示意图">
                <defs>
                    <linearGradient id="estuary-sea-bg" x1="0" y1="0" x2="1" y2="1">
                        <stop offset="0%" stop-color="#E3F2FA" />
                        <stop offset="55%" stop-color="#EEF7FC" />
                        <stop offset="100%" stop-color="#F6FBFD" />
                    </linearGradient>
                    <linearGradient id="estuary-land" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stop-color="#EDF2F6" />
                        <stop offset="100%" stop-color="#E2EBF1" />
                    </linearGradient>
                    <filter id="pill-shadow" x="-10%" y="-20%" width="120%" height="160%">
                        <feDropShadow dx="0" dy="1" stdDeviation="1.5" flood-color="#0F172A" flood-opacity="0.12" />
                    </filter>
                </defs>

                <!-- 海域底色 -->
                <rect x="0" y="0" :width="WIDTH" :height="HEIGHT" rx="14" fill="url(#estuary-sea-bg)" />

                <!-- 轻量化经纬参考网格 -->
                <g stroke="#CBE0EC" stroke-width="0.8" stroke-dasharray="4 6" opacity="0.55">
                    <line x1="0" y1="140" :x2="WIDTH" y2="140" />
                    <line x1="0" y1="280" :x2="WIDTH" y2="280" />
                    <line x1="0" y1="420" :x2="WIDTH" y2="420" />
                    <line x1="250" y1="0" x2="250" :y2="HEIGHT" />
                    <line x1="500" y1="0" x2="500" :y2="HEIGHT" />
                    <line x1="750" y1="0" x2="750" :y2="HEIGHT" />
                </g>

                <!-- 珠江口抽象岸线与陆地轮廓（纯矢量离线海图） -->
                <g fill="url(#estuary-land)" stroke="#C6D9E5" stroke-width="1.4" opacity="0.9">
                    <!-- 珠江口北岸与西岸（广州-中山-珠海-澳门） -->
                    <path d="M 0,0 L 560,0 L 520,74 C 460,92 415,126 392,166 C 368,208 352,258 336,312 C 322,360 302,404 274,452 C 254,486 218,524 180,560 L 0,560 Z" />
                    <!-- 珠江口东岸（东莞-深圳） -->
                    <path d="M 638,0 L 1000,0 L 1000,370 C 920,348 848,334 780,322 C 724,312 678,292 646,256 C 618,224 606,184 612,136 C 618,86 626,42 638,0 Z" />
                    <!-- 香港与大屿山轮廓 -->
                    <path d="M 730,394 C 758,382 802,388 836,408 C 858,422 868,448 846,466 C 818,488 764,484 736,460 C 714,442 712,406 730,394 Z" />
                    <!-- 水域标识文字 -->
                    <text x="488" y="294" text-anchor="middle" font-size="14" font-weight="600" letter-spacing="8" fill="#89B1C7" stroke="none">珠 江 口 水 域</text>
                </g>

                <!-- 航线连线（贝塞尔错位航道 + 方向箭头 + 航线名胶囊） -->
                <g>
                    <g
                        v-for="edge in edges"
                        :key="`route-${edge.id}`"
                        :opacity="edge.dimmed ? 0.25 : 1"
                    >
                        <path
                            :d="edge.path"
                            fill="none"
                            :stroke="edge.inactive ? '#94A3B8' : '#2C86AE'"
                            :stroke-width="edge.inactive ? 2 : 3"
                            :stroke-dasharray="edge.inactive ? '7 6' : 'none'"
                            stroke-linecap="round"
                        />
                        <!-- 航向箭头 -->
                        <g :transform="`translate(${edge.arrowX.toFixed(1)},${edge.arrowY.toFixed(1)}) rotate(${edge.arrowAngle.toFixed(1)})`">
                            <polygon
                                points="6,0 -5,-4.5 -2.5,0 -5,4.5"
                                :fill="edge.inactive ? '#94A3B8' : '#0B6E99'"
                            />
                        </g>
                        <!-- 航线名称胶囊（白底防重叠） -->
                        <g :transform="`translate(${edge.lx},${edge.ly})`">
                            <rect
                                :x="-Math.max(36, edge.name.length * 6.2 + 8)"
                                y="-10"
                                :width="Math.max(72, edge.name.length * 12.4 + 16)"
                                height="20"
                                rx="10"
                                fill="rgba(255,255,255,0.92)"
                                :stroke="edge.inactive ? '#CBD5E1' : '#B9D9E8'"
                                stroke-width="1"
                            />
                            <text
                                y="4"
                                text-anchor="middle"
                                font-size="11"
                                font-weight="600"
                                :fill="edge.inactive ? '#64748B' : '#1E4E68'"
                            >{{ edge.name }}{{ edge.inactive ? '（停运）' : '' }}</text>
                        </g>
                    </g>
                </g>

                <!-- 港口节点 -->
                <g
                    v-for="name in portNames"
                    :key="`port-${name}`"
                    class="svg-clickable"
                    :opacity="isPortDimmed(name) ? 0.34 : 1"
                    @click="selectPort(name)"
                >
                    <title>{{ name }}（点击查看港口实时概况）</title>
                    <circle
                        v-if="selection && selection.kind === 'port' && selection.port === name"
                        :cx="positions[name].x"
                        :cy="positions[name].y"
                        :r="PORT_RADIUS + 7"
                        fill="rgba(11, 110, 153, 0.14)"
                        stroke="#0B6E99"
                        stroke-width="1.5"
                        stroke-dasharray="4 3"
                    />
                    <circle
                        :cx="positions[name].x"
                        :cy="positions[name].y"
                        :r="PORT_RADIUS"
                        fill="#FFFFFF"
                        :stroke="selectedPort === name ? '#B45309' : '#0B6E99'"
                        :stroke-width="selectedPort === name ? 3.5 : 2.5"
                        filter="url(#pill-shadow)"
                    />
                    <circle
                        :cx="positions[name].x"
                        :cy="positions[name].y"
                        r="16"
                        fill="#E6F4FA"
                    />
                    <text
                        :x="positions[name].x"
                        :y="positions[name].y + 5"
                        text-anchor="middle"
                        font-size="13"
                        font-weight="700"
                        fill="#0B6E99"
                    >港</text>
                    <!-- 港口名称底牌 -->
                    <rect
                        :x="positions[name].x - Math.max(30, name.length * 7 + 8)"
                        :y="positions[name].y + PORT_RADIUS + 6"
                        :width="Math.max(60, name.length * 14 + 16)"
                        height="21"
                        rx="6"
                        fill="rgba(255,255,255,0.92)"
                        stroke="#D8E4EC"
                        stroke-width="1"
                    />
                    <text
                        :x="positions[name].x"
                        :y="positions[name].y + PORT_RADIUS + 20"
                        text-anchor="middle"
                        font-size="12"
                        font-weight="700"
                        fill="#0F172A"
                    >{{ name }}</text>

                    <!-- 主角标（ADMIN=空闲船 / SELLER&PASSENGER=在泊正常船） -->
                    <g v-if="!isPortDimmed(name) && portPrimaryBadge(name) > 0">
                        <circle
                            :cx="positions[name].x + 20"
                            :cy="positions[name].y - 18"
                            r="11"
                            fill="#0F766E"
                            stroke="#FFFFFF"
                            stroke-width="1.5"
                        />
                        <text
                            :x="positions[name].x + 20"
                            :y="positions[name].y - 14"
                            text-anchor="middle"
                            font-size="10"
                            font-weight="700"
                            fill="#FFFFFF"
                        >{{ portPrimaryBadge(name) }}</text>
                    </g>
                    <!-- 次角标（ADMIN=占用船 / SELLER&PASSENGER=近期可售班次） -->
                    <g v-if="!isPortDimmed(name) && portSecondaryBadge(name) > 0">
                        <circle
                            :cx="positions[name].x - 20"
                            :cy="positions[name].y - 18"
                            r="11"
                            :fill="mode === 'ADMIN' ? '#94A3B8' : '#0B6E99'"
                            stroke="#FFFFFF"
                            stroke-width="1.5"
                        />
                        <text
                            :x="positions[name].x - 20"
                            :y="positions[name].y - 14"
                            text-anchor="middle"
                            font-size="10"
                            font-weight="700"
                            fill="#FFFFFF"
                        >{{ portSecondaryBadge(name) }}</text>
                    </g>
                </g>

                <!-- 在港停泊船只 -->
                <g
                    v-for="marker in portMarkers"
                    :key="marker.key"
                    class="svg-clickable"
                    :transform="`translate(${marker.x},${marker.y})`"
                    @click="selectDocked(marker.ship, marker.port)"
                >
                    <title>{{ shipTip(marker.ship) }}</title>
                    <circle
                        r="8.5"
                        :fill="marker.ship.idle !== false ? '#0F766E' : '#94A3B8'"
                        stroke="#FFFFFF"
                        stroke-width="2"
                    />
                    <text
                        :x="marker.textX"
                        y="4"
                        :text-anchor="marker.textAnchor"
                        font-size="11"
                        font-weight="600"
                        fill="#1E293B"
                    >{{ marker.ship.shipName }}</text>
                </g>

                <!-- 正在航线上的在途船只（带航向客轮图标 + 进度胶囊） -->
                <g
                    v-for="marker in transitMarkers"
                    :key="marker.key"
                    class="svg-clickable"
                    :opacity="marker.dimmed ? 0.28 : 1"
                    :transform="`translate(${marker.x},${marker.y})`"
                    @click="selectTransit(marker.ship)"
                >
                    <title>{{ shipTip(marker.ship) }}</title>
                    <!-- 航行波纹脉冲环 -->
                    <circle
                        class="transit-pulse"
                        r="16"
                        fill="rgba(217, 119, 6, 0.18)"
                        stroke="#D97706"
                        stroke-width="1.2"
                    />
                    <circle
                        v-if="selection && selection.kind === 'transit' && selection.id === marker.key"
                        r="20"
                        fill="none"
                        stroke="#0B6E99"
                        stroke-width="2"
                    />
                    <!-- 旋转指向航向的客轮图标 -->
                    <g :transform="`rotate(${marker.angle.toFixed(1)})`" filter="url(#pill-shadow)">
                        <path
                            d="M 14,0 L 6,-7 L -12,-7 L -14,0 L -12,7 L 6,7 Z"
                            fill="#D97706"
                            stroke="#FFFFFF"
                            stroke-width="1.8"
                        />
                        <rect x="-7" y="-3.2" width="11" height="6.4" rx="2" fill="#FEF3C7" />
                    </g>
                    <!-- 船名 + 实时进度胶囊 -->
                    <g :transform="`translate(0, ${marker.labelY})`" filter="url(#pill-shadow)">
                        <rect
                            :x="-Math.max(40, (marker.ship.shipName.length * 6 + 24))"
                            y="-10"
                            :width="Math.max(80, (marker.ship.shipName.length * 12 + 48))"
                            height="20"
                            rx="10"
                            fill="#FFFBEB"
                            stroke="#D97706"
                            stroke-width="1.2"
                        />
                        <text y="3.5" text-anchor="middle" font-size="10.5" font-weight="700" fill="#92400E">
                            {{ marker.ship.shipName }} · {{ marker.pct }}%
                        </text>
                    </g>
                </g>

                <!-- 左上角实时数据时间胶囊（每秒同步走字） -->
                <g transform="translate(16, 14)">
                    <rect width="268" height="28" rx="8" fill="rgba(255,255,255,0.92)" stroke="#C7E0EC" />
                    <circle cx="14" cy="14" r="4" fill="#0F766E" class="live-dot" />
                    <text x="25" y="18" font-size="12" font-weight="700" fill="#0F172A">
                        实时同步 {{ asOf ? formatTs(liveNowMs) : formatAsOf(asOf) }}
                    </text>
                </g>

                <!-- 右下角简洁指北针 -->
                <g transform="translate(956, 514)" opacity="0.72">
                    <circle r="18" fill="rgba(255,255,255,0.85)" stroke="#B8D1DF" />
                    <polygon points="0,-12 4,2 0,-1 -4,2" fill="#0B6E99" />
                    <polygon points="0,12 4,2 0,5 -4,2" fill="#94A3B8" />
                    <text y="-14" text-anchor="middle" font-size="9" font-weight="700" fill="#0B6E99">N</text>
                </g>
            </svg>
        </div>

        <!-- 图例栏（保留 .legend 与 ADMIN 关键字以兼容回归断言） -->
        <div class="legend">
            <template v-if="mode === 'ADMIN'">
                <span><i class="dot idle" /> 空闲可排班</span>
                <span><i class="dot busy" /> 占用 / 非正常</span>
                <span><i class="dot transit" /> 在途</span>
                <span v-if="suspendedCount > 0 && !showSuspended" class="muted">
                    （已默认隐藏 {{ suspendedCount }} 条停运航线）
                </span>
            </template>
            <template v-else>
                <span><i class="dot idle" /> 在泊正常</span>
                <span><i class="dot transit" /> 在途航行中</span>
                <span><i class="dot lane" /> 运营航线</span>
            </template>
            <span class="hint">珠江口航线态势示意图（按航线与班次时间实时推导，点击船舶或港口查看详情）</span>
        </div>

        <!-- 底部交互态势详情栏 -->
        <div class="detail-panel">
            <!-- 选中在途船 -->
            <div v-if="selection && selection.kind === 'transit'" class="detail-card">
                <div class="detail-head">
                    <div class="detail-title">
                        <strong>{{ selection.data.shipName }}</strong>
                        <el-tag type="warning" size="small">在途 · {{ liveProgressPercent(selection.data) }}%</el-tag>
                        <span class="muted">{{ selection.data.shipType || '' }} · {{ selection.data.totalSeats || '—' }} 座</span>
                    </div>
                    <div class="detail-actions">
                        <el-button
                            v-if="mode === 'ADMIN' && selection.data.scheduleId"
                            size="small"
                            type="primary"
                            plain
                            @click="emit('action', { type: 'admin-schedule', scheduleId: selection.data.scheduleId })"
                        >查看班次详情</el-button>
                        <el-button
                            v-if="mode === 'SELLER' && selection.data.scheduleId"
                            size="small"
                            type="primary"
                            plain
                            @click="emit('action', { type: 'seller-checkin', scheduleId: selection.data.scheduleId })"
                        >前往检票核验</el-button>
                        <el-button size="small" text @click="clearSelection">返回总览</el-button>
                    </div>
                </div>
                <div class="detail-grid">
                    <div><span class="muted">当前航线</span><div class="route-hero">{{ formatRouteTitle(selection.data.startPort, selection.data.endPort, selection.data.routeName) }}</div></div>
                    <div><span class="muted">发船时间</span><div>{{ formatDateTime(selection.data.departTime) }}</div></div>
                    <div><span class="muted">预计到达</span><div>{{ formatDateTime(selection.data.arriveTime) }}（{{ formatRemaining(selection.data.arriveTime) }}）</div></div>
                    <div v-if="mode === 'SELLER'">
                        <span class="muted">售检票概况</span>
                        <div>已售 {{ selection.data.soldSeats ?? 0 }} · 余票 {{ selection.data.remainingSeats ?? 0 }} · 已检 {{ selection.data.checkedInCount ?? 0 }}</div>
                    </div>
                </div>
                <el-progress :percentage="liveProgressPercent(selection.data)" status="warning" :stroke-width="10" />
            </div>

            <!-- 选中港口 -->
            <div v-else-if="selection && selection.kind === 'port'" class="detail-card">
                <div class="detail-head">
                    <div class="detail-title">
                        <strong>{{ selection.port }}</strong>
                        <el-tag type="primary" size="small">港口实时概况</el-tag>
                    </div>
                    <div class="detail-actions">
                        <el-button
                            v-if="mode === 'PASSENGER'"
                            size="small"
                            type="primary"
                            plain
                            @click="emit('action', { type: 'passenger-search', port: selection.port })"
                        >查询从该港出发班次</el-button>
                        <el-button
                            v-if="mode === 'SELLER'"
                            size="small"
                            type="primary"
                            plain
                            @click="emit('action', { type: 'seller-sell', port: selection.port })"
                        >去代售开票</el-button>
                        <el-button
                            v-if="mode === 'ADMIN'"
                            size="small"
                            type="primary"
                            plain
                            @click="emit('action', { type: 'admin-schedules', port: selection.port })"
                        >去安排班次</el-button>
                        <el-button size="small" text @click="clearSelection">返回总览</el-button>
                    </div>
                </div>
                <div v-if="!selectedPortGroup" class="muted">
                    当前港口已由筛选条件排除，清空港口筛选即可查看该港实时数据。
                </div>
                <template v-else-if="mode === 'ADMIN'">
                    <div class="port-detail-row">
                        <span class="muted">空闲可排班：</span>
                        <template v-if="selectedPortGroup.idleShips?.length">
                            <el-tag v-for="s in selectedPortGroup.idleShips" :key="s.id" type="success" size="small">{{ s.shipName }}</el-tag>
                        </template>
                        <span v-else class="muted">暂无</span>
                    </div>
                    <div class="port-detail-row">
                        <span class="muted">占用 / 不可用：</span>
                        <template v-if="selectedPortGroup.busyShips?.length">
                            <el-tag v-for="s in selectedPortGroup.busyShips" :key="s.id" type="info" size="small">
                                {{ s.shipName }} · {{ s.busyReason || s.status }}
                            </el-tag>
                        </template>
                        <span v-else class="muted">—</span>
                    </div>
                </template>
                <template v-else>
                    <div class="port-detail-row">
                        <span class="muted">在泊正常船：</span>
                        <template v-if="selectedPortGroup.dockedShips?.length">
                            <el-tag v-for="s in selectedPortGroup.dockedShips" :key="s.shipId" type="success" size="small">
                                {{ s.shipName }}（{{ s.shipType }}）
                            </el-tag>
                        </template>
                        <span v-else class="muted">暂无在泊船</span>
                    </div>
                    <div v-if="selectedPortGroup.upcomingSchedules?.length" class="upcoming-strip">
                        <div v-for="sc in selectedPortGroup.upcomingSchedules" :key="sc.scheduleId" class="upcoming-item">
                            <span><strong>{{ sc.routeName }}</strong> · {{ formatDateTime(sc.departTime) }} · {{ sc.shipName }}</span>
                            <span class="upcoming-meta">
                                <span v-if="mode === 'PASSENGER'">{{ formatMoney(sc.price) }} · 余 {{ sc.remainingSeats }} 座</span>
                                <span v-else>已售 {{ sc.soldSeats }} / 余 {{ sc.remainingSeats }} / 已检 {{ sc.checkedInCount }}</span>
                                <el-button
                                    v-if="mode === 'PASSENGER'"
                                    size="small"
                                    type="primary"
                                    :disabled="sc.remainingSeats <= 0"
                                    @click="emit('action', { type: 'passenger-buy', scheduleId: sc.scheduleId })"
                                >购票</el-button>
                                <el-button
                                    v-else
                                    size="small"
                                    type="primary"
                                    plain
                                    @click="emit('action', { type: 'seller-checkin', scheduleId: sc.scheduleId })"
                                >检票</el-button>
                            </span>
                        </div>
                    </div>
                    <div v-else class="muted">该港暂无近期在售班次。</div>
                </template>
            </div>

            <!-- 选中在泊船 -->
            <div v-else-if="selection && selection.kind === 'docked'" class="detail-card">
                <div class="detail-head">
                    <div class="detail-title">
                        <strong>{{ selection.data.shipName }}</strong>
                        <el-tag :type="selection.data.idle === false ? 'info' : 'success'" size="small">
                            {{ selection.data.idle === false ? (selection.data.busyReason || selection.data.status) : '停泊在港' }}
                        </el-tag>
                        <span class="muted">{{ selection.port }} · {{ selection.data.shipType || '' }} · {{ selection.data.totalSeats || '—' }} 座</span>
                    </div>
                    <el-button size="small" text @click="clearSelection">返回总览</el-button>
                </div>
                <div v-if="selection.data.nextRouteName" class="muted">
                    下一待发班次：{{ selection.data.nextRouteName }}（{{ formatDateTime(selection.data.nextDepartTime) }}）
                </div>
            </div>

            <!-- 默认总览：展示当前所有在途船只快览卡片 -->
            <div v-else class="transit-overview">
                <div class="overview-head">
                    <strong>当前航线上运行中的船只（{{ inTransit.length }} 艘）</strong>
                    <span class="muted">点击任意卡片或地图图标可查看详情</span>
                </div>
                <div v-if="inTransit.length" class="transit-cards">
                    <button
                        v-for="ship in inTransit"
                        :key="transitKey(ship)"
                        type="button"
                        class="transit-card"
                        @click="selectTransit(ship)"
                    >
                        <div class="tc-top">
                            <strong>{{ ship.shipName }}</strong>
                            <span class="tc-pct">{{ liveProgressPercent(ship) }}%</span>
                        </div>
                        <div class="tc-route">{{ formatRouteTitle(ship.startPort, ship.endPort, ship.routeName) }}</div>
                        <div class="tc-bar"><span :style="{ width: `${Math.max(4, liveProgressPercent(ship))}%` }" /></div>
                        <div class="tc-time">
                            <span>预计到达 {{ formatDateTime(ship.arriveTime).slice(11, 16) }}</span>
                            <span>{{ formatRemaining(ship.arriveTime) }}</span>
                        </div>
                    </button>
                </div>
                <div v-else class="muted">当前时刻暂无正在航行中的船只，点击地图上的港口节点可查看停泊与班次信息。</div>
            </div>
        </div>
    </div>
</template>

<style scoped>
.port-map {
    width: 100%;
    display: flex;
    flex-direction: column;
    gap: 12px;
}

.map-canvas-wrap svg {
    display: block;
    width: 100%;
    height: auto;
    border: 1px solid var(--ferry-border);
    border-radius: 12px;
}

.svg-clickable {
    cursor: pointer;
}

.transit-pulse,
.live-dot {
    animation: ferry-pulse 2.2s ease-in-out infinite;
}

@keyframes ferry-pulse {
    0%, 100% {
        opacity: 0.72;
    }
    50% {
        opacity: 0.25;
    }
}

@media (prefers-reduced-motion: reduce) {
    .transit-pulse,
    .live-dot {
        animation: none;
    }
}

.legend {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 14px;
    font-size: 13px;
    color: var(--ferry-text-muted);
}

.legend span {
    display: inline-flex;
    align-items: center;
}

.legend .hint {
    margin-left: auto;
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

.dot.lane {
    width: 14px;
    height: 3px;
    border-radius: 2px;
    background: #2C86AE;
}

.detail-panel {
    border: 1px solid var(--ferry-border);
    border-radius: 10px;
    background: #F8FBFD;
    padding: 12px 14px;
}

.detail-card {
    display: flex;
    flex-direction: column;
    gap: 10px;
}

.detail-head,
.overview-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    flex-wrap: wrap;
}

.detail-title {
    display: inline-flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
}

.detail-actions {
    display: inline-flex;
    align-items: center;
    gap: 8px;
}

.detail-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
    gap: 10px;
    font-size: 13px;
}

.port-detail-row {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    font-size: 13px;
}

.upcoming-strip {
    display: flex;
    flex-direction: column;
    gap: 6px;
}

.upcoming-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 10px;
    flex-wrap: wrap;
    padding: 8px 10px;
    background: #FFFFFF;
    border: 1px solid var(--ferry-border-light);
    border-radius: 8px;
    font-size: 13px;
}

.upcoming-meta {
    display: inline-flex;
    align-items: center;
    gap: 10px;
}

.transit-cards {
    margin-top: 10px;
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
    gap: 10px;
}

.transit-card {
    text-align: left;
    padding: 10px 12px;
    border: 1px solid #EBD5B3;
    border-radius: 10px;
    background: #FFFFFF;
    cursor: pointer;
    font: inherit;
    display: flex;
    flex-direction: column;
    gap: 6px;
    transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

.transit-card:hover {
    border-color: #D97706;
    box-shadow: 0 2px 8px rgba(217, 119, 6, 0.12);
}

.tc-top,
.tc-time {
    display: flex;
    align-items: center;
    justify-content: space-between;
    font-size: 12px;
}

.tc-top strong {
    font-size: 14px;
    color: var(--ferry-text-primary);
}

.tc-pct {
    padding: 1px 7px;
    border-radius: 999px;
    background: #FEF3C7;
    color: #92400E;
    font-weight: 700;
}

.tc-route {
    font-size: 13px;
    color: var(--ferry-text-regular);
}

.tc-bar {
    height: 6px;
    border-radius: 999px;
    background: #F1F5F9;
    overflow: hidden;
}

.tc-bar span {
    display: block;
    height: 100%;
    border-radius: 999px;
    background: linear-gradient(90deg, #0B6E99 0%, #D97706 100%);
}

.tc-time {
    color: var(--ferry-text-muted);
}
</style>
