import { describe, expect, it, vi } from 'vitest'
import { usePaging } from './usePaging'

function deferred() {
    let resolve
    let reject
    const promise = new Promise((res, rej) => {
        resolve = res
        reject = rej
    })
    return { promise, resolve, reject }
}

describe('usePaging', () => {
    it('loads page data and changes page size back to page one', async () => {
        const loader = vi.fn()
            .mockResolvedValueOnce({ data: { total: 25, page: 1, size: 10, items: [{ id: 1 }] } })
            .mockResolvedValueOnce({ data: { total: 25, page: 1, size: 20, items: [{ id: 2 }] } })
        const paging = usePaging(loader)

        await paging.load()
        expect(paging.items.value).toEqual([{ id: 1 }])
        expect(paging.total.value).toBe(25)

        await paging.changePage(2)
        expect(loader).toHaveBeenLastCalledWith({ page: 2, size: 10 })

        await paging.changeSize(20)
        expect(loader).toHaveBeenLastCalledWith({ page: 1, size: 20 })
        expect(paging.page.value).toBe(1)
    })

    it('resets page when filters are reapplied', async () => {
        const loader = vi.fn().mockResolvedValue({ data: { total: 0, page: 1, size: 10, items: [] } })
        const paging = usePaging(loader)
        paging.page.value = 3

        await paging.reload({ username: 'a' })

        expect(loader).toHaveBeenLastCalledWith({ username: 'a', page: 1, size: 10 })
    })

    it('ignores a stale response that arrives after a newer request', async () => {
        const first = deferred()
        const second = deferred()
        const loader = vi.fn()
            .mockReturnValueOnce(first.promise)
            .mockReturnValueOnce(second.promise)
        const paging = usePaging(loader)

        const firstLoad = paging.load()
        const secondLoad = paging.load()
        second.resolve({ data: { total: 1, page: 1, size: 10, items: [{ id: 2 }] } })
        await secondLoad
        first.resolve({ data: { total: 1, page: 1, size: 10, items: [{ id: 1 }] } })
        await firstLoad

        expect(paging.items.value).toEqual([{ id: 2 }])
    })
})
