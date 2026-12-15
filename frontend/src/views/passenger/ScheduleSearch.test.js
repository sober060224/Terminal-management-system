import { nextTick } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, {
    ElDatePicker,
    ElRadioGroup,
    ElSelect,
    ElSwitch
} from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({ list: vi.fn() }))
const push = vi.hoisted(() => vi.fn())

vi.mock('../../api', () => ({
    scheduleApi: { list: api.list }
}))

vi.mock('vue-router', () => ({
    useRoute: () => ({ query: {} }),
    useRouter: () => ({ push })
}))

import ScheduleSearch from './ScheduleSearch.vue'

const STORAGE_KEY = 'ferry.scheduleSearch.filters.v1'
const WEEKDAYS = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']

function pad2(value) {
    return String(value).padStart(2, '0')
}

function localDate(offset = 0) {
    const date = new Date()
    date.setHours(12, 0, 0, 0)
    date.setDate(date.getDate() + offset)
    return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`
}

function weekdayOf(dateText) {
    const [year, month, day] = dateText.split('-').map(Number)
    return WEEKDAYS[new Date(Date.UTC(year, month - 1, day)).getUTCDay()]
}

const today = localDate(0)
const tomorrow = localDate(1)
const dayAfter = localDate(2)

function schedules() {
    return [
        {
            id: 1,
            routeName: '穗港晨航',
            startPort: '广州港',
            endPort: '香港港',
            shipName: '晨光号',
            shipType: '高速船',
            durationMin: 150,
            departTime: `${today}T08:00:00`,
            arriveTime: `${today}T10:30:00`,
            price: '120.00',
            remainingSeats: 12
        },
        {
            id: 2,
            routeName: '穗澳快线',
            startPort: '广州港',
            endPort: '澳门港',
            shipName: '海风号',
            shipType: '豪华船',
            durationMin: 90,
            departTime: `${today}T09:15:00`,
            price: '80.00',
            remainingSeats: 5
        },
        {
            id: 3,
            routeName: '深珠假日',
            startPort: '深圳港',
            endPort: '珠海港',
            shipName: '湾区号',
            shipType: '普通船',
            durationMin: 180,
            departTime: `${tomorrow}T07:30:00`,
            price: '100.00',
            remainingSeats: 20
        },
        {
            id: 4,
            routeName: '穗港晚航',
            startPort: '广州港',
            endPort: '香港港',
            shipName: '暮色号',
            shipType: '高速船',
            durationMin: 120,
            departTime: `${tomorrow}T22:30:00`,
            arriveTime: `${dayAfter}T00:30:00`,
            price: '60.00',
            remainingSeats: 0
        },
        {
            id: 5,
            routeName: '澳港穿梭',
            startPort: '澳门港',
            endPort: '香港港',
            shipName: '星帆号',
            shipType: '高速船',
            durationMin: 90,
            departTime: `${dayAfter}T10:00:00`,
            arriveTime: `${dayAfter}T11:30:00`,
            price: '90.00',
            remainingSeats: 15
        },
        {
            id: 6,
            routeName: '维港返航',
            startPort: '香港港',
            endPort: '广州港',
            shipName: '维港号',
            shipType: '普通船',
            durationMin: 120,
            departTime: `${today}T14:00:00`,
            price: '110.00',
            remainingSeats: 8
        }
    ]
}

async function settle() {
    await nextTick()
    await flushPromises()
    await nextTick()
}

function mountPage() {
    return mount(ScheduleSearch, {
        global: { plugins: [ElementPlus] }
    })
}

function rows(wrapper) {
    return wrapper.findAll('.schedule-card')
}

function rowTexts(wrapper) {
    return rows(wrapper).map(row => row.text())
}

function buttonByText(wrapper, text) {
    return wrapper.findAll('button').find(button => {
        const label = button.find('.cal-label')
        return (label.exists() ? label.text().trim() : button.text().trim()) === text
    })
}

async function setSelect(wrapper, index, value) {
    const select = wrapper.findAllComponents(ElSelect)[index]
    select.vm.$emit('update:modelValue', value)
    select.vm.$emit('change', value)
    await settle()
}

beforeEach(() => {
    vi.clearAllMocks()
    sessionStorage.clear()
    api.list.mockResolvedValue({ data: schedules() })
})

describe('ScheduleSearch 乘客查票页', () => {
    it('展示格式化时刻、票价与余票状态，售罄班次禁用购票', async () => {
        const wrapper = mountPage()
        await settle()

        expect(wrapper.text()).toContain('共 6 个在售班次')
        expect(wrapper.text()).toContain('08:00')
        expect(wrapper.text()).toContain(weekdayOf(today))
        expect(wrapper.text()).toContain(today.slice(5))
        expect(wrapper.text()).toContain('到达 10:30')
        expect(wrapper.text()).toContain('+1天')
        expect(wrapper.findAll('.card-route')[0].text().replace(/\s+/g, '')).toBe('广州→香港')
        expect(wrapper.text()).not.toMatch(/\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/)

        expect(wrapper.findAll('.price-amount')[0].text()).toBe('120.00')
        expect(wrapper.findAll('.price-unit')[0].text()).toBe('元')
        expect(wrapper.findAll('.stock-pill').map(item => item.text())).toEqual(
            expect.arrayContaining(['余 12 张', '仅剩 5 张', '已售罄'])
        )

        const soldOutRow = rows(wrapper).find(row => row.text().includes('暮色号'))
        expect(soldOutRow).toBeTruthy()
        const soldOutButton = soldOutRow.findAll('button')
            .find(button => button.text().trim() === '已售罄')
        expect(soldOutButton).toBeTruthy()
        expect(soldOutButton.attributes('disabled')).toBeDefined()
        await soldOutButton.trigger('click')
        expect(push).not.toHaveBeenCalled()
    })

    it('互换起止港后同步更新筛选结果', async () => {
        const wrapper = mountPage()
        await settle()
        await setSelect(wrapper, 0, '广州港')
        await setSelect(wrapper, 1, '香港港')
        expect(rowTexts(wrapper).some(text => text.includes('晨光号'))).toBe(true)
        expect(rowTexts(wrapper).some(text => text.includes('维港号'))).toBe(false)

        await wrapper.find('.swap-button').trigger('click')
        await settle()

        expect(wrapper.findAllComponents(ElSelect)[0].props('modelValue')).toBe('香港港')
        expect(wrapper.findAllComponents(ElSelect)[1].props('modelValue')).toBe('广州港')
        expect(rowTexts(wrapper)).toHaveLength(1)
        expect(rowTexts(wrapper)[0]).toContain('维港号')
    })

    it('快捷日期与仅看有票即时联动', async () => {
        const wrapper = mountPage()
        await settle()

        await buttonByText(wrapper, '今天').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(3)
        expect(rowTexts(wrapper).some(text => text.includes('晨光号'))).toBe(true)

        await buttonByText(wrapper, '明天').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(2)
        expect(rowTexts(wrapper).some(text => text.includes('湾区号'))).toBe(true)

        await buttonByText(wrapper, '后天').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(1)
        expect(rowTexts(wrapper)[0]).toContain('星帆号')

        await buttonByText(wrapper, '全部日期').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(6)

        wrapper.findComponent(ElSwitch).vm.$emit('update:modelValue', true)
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(5)
        expect(rowTexts(wrapper).some(text => text.includes('暮色号'))).toBe(false)
    })

    it('按最早发船、票价最低与余票最多切换排序', async () => {
        const wrapper = mountPage()
        await settle()
        expect(rowTexts(wrapper)[0]).toContain('晨光号')
        expect(rowTexts(wrapper).at(-1)).toContain('星帆号')

        wrapper.findComponent(ElRadioGroup).vm.$emit('update:modelValue', 'price')
        await settle()
        expect(rowTexts(wrapper)[0]).toContain('暮色号')
        expect(rowTexts(wrapper).at(-1)).toContain('晨光号')

        wrapper.findComponent(ElRadioGroup).vm.$emit('update:modelValue', 'duration')
        await settle()
        expect(rowTexts(wrapper)[0]).toContain('海风号')

        wrapper.findComponent(ElRadioGroup).vm.$emit('update:modelValue', 'remainingSeats')
        await settle()
        expect(rowTexts(wrapper)[0]).toContain('湾区号')
        expect(rowTexts(wrapper).at(-1)).toContain('暮色号')
    })

    it('支持 12306 船型快捷筛选与发船时段筛选，且日期条含 14 天', async () => {
        const wrapper = mountPage()
        await settle()

        // 全部日期 + 14 天 = 15 项
        expect(wrapper.findAll('.cal-day')).toHaveLength(15)

        await buttonByText(wrapper, '只看豪华船').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(1)
        expect(rowTexts(wrapper)[0]).toContain('海风号')

        await buttonByText(wrapper, '全部船型').trigger('click')
        await settle()
        await buttonByText(wrapper, '晚班 18-24').trigger('click')
        await settle()
        expect(rowTexts(wrapper)).toHaveLength(1)
        expect(rowTexts(wrapper)[0]).toContain('暮色号')
    })

    it('写入 sessionStorage 并在返回时还原，重置后同步清空', async () => {
        const first = mountPage()
        await settle()
        await setSelect(first, 0, '广州港')
        await setSelect(first, 1, '香港港')
        first.findComponent(ElDatePicker).vm.$emit('update:modelValue', today)
        await settle()
        first.findComponent(ElSwitch).vm.$emit('update:modelValue', true)
        await settle()
        first.findComponent(ElRadioGroup).vm.$emit('update:modelValue', 'price')
        await settle()

        expect(JSON.parse(sessionStorage.getItem(STORAGE_KEY))).toEqual({
            startPort: '广州港',
            endPort: '香港港',
            departDate: today,
            onlyAvailable: true,
            sortBy: 'price'
        })
        first.unmount()

        const second = mountPage()
        await settle()
        expect(second.findAllComponents(ElSelect)[0].props('modelValue')).toBe('广州港')
        expect(second.findAllComponents(ElSelect)[1].props('modelValue')).toBe('香港港')
        expect(second.findComponent(ElDatePicker).props('modelValue')).toBe(today)
        expect(second.findComponent(ElSwitch).props('modelValue')).toBe(true)
        expect(second.findComponent(ElRadioGroup).props('modelValue')).toBe('price')
        expect(rowTexts(second)).toHaveLength(1)
        expect(rowTexts(second)[0]).toContain('晨光号')

        await buttonByText(second, '重置').trigger('click')
        await settle()
        expect(sessionStorage.getItem(STORAGE_KEY)).toBeNull()
        expect(second.findAllComponents(ElSelect)[0].props('modelValue')).toBe('')
        expect(second.findAllComponents(ElSelect)[1].props('modelValue')).toBe('')
        expect(second.findComponent(ElDatePicker).props('modelValue')).toBe('')
        expect(second.findComponent(ElSwitch).props('modelValue')).toBe(false)
        expect(second.findComponent(ElRadioGroup).props('modelValue')).toBe('departTime')
        expect(rowTexts(second)).toHaveLength(6)
    })

    it('查询按钮以原生 submit 触发回车查询', async () => {
        const wrapper = mountPage()
        await settle()
        const queryButton = buttonByText(wrapper, '查询')
        expect(queryButton.attributes('type')).toBe('submit')
        await wrapper.find('form.search-filters').trigger('submit')
        await settle()
        expect(api.list).toHaveBeenCalledTimes(2)
    })
})
