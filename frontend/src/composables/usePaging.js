import { computed, ref } from 'vue'

/**
 * 管理端分页的单一入口。
 *
 * loader 接收 { page, size, ...extra }，返回后端的统一响应体或 PageView 数据。
 * 每次请求递增序号，慢请求返回时不会覆盖较新的筛选结果。
 */
export function usePaging(loader, { initialPage = 1, initialSize = 10 } = {}) {
    const page = ref(initialPage)
    const size = ref(initialSize)
    const total = ref(0)
    const items = ref([])
    const loading = ref(false)
    const error = ref('')
    let requestSequence = 0

    const pageCount = computed(() => Math.max(1, Math.ceil(total.value / size.value)))

    async function load(extra = {}) {
        const sequence = ++requestSequence
        loading.value = true
        error.value = ''
        try {
            const response = await loader({ ...extra, page: page.value, size: size.value })
            if (sequence !== requestSequence) return
            const data = response && response.data ? response.data : response
            items.value = Array.isArray(data && data.items) ? data.items : []
            total.value = Number(data && data.total) || 0
            if (data && Number(data.page) >= 1) page.value = Number(data.page)
            if (data && Number(data.size) >= 1) size.value = Number(data.size)
        } catch (e) {
            if (sequence !== requestSequence) return
            items.value = []
            total.value = 0
            error.value = (e && e.message) || '加载失败'
        } finally {
            if (sequence === requestSequence) loading.value = false
        }
    }

    async function changePage(nextPage, extra = {}) {
        page.value = nextPage
        await load(extra)
    }

    async function changeSize(nextSize, extra = {}) {
        size.value = nextSize
        page.value = 1
        await load(extra)
    }

    async function reload(extra = {}) {
        page.value = 1
        await load(extra)
    }

    return {
        page,
        size,
        total,
        items,
        loading,
        error,
        pageCount,
        load,
        changePage,
        changeSize,
        reload
    }
}
