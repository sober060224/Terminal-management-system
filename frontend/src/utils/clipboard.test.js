import { afterEach, describe, expect, it, vi } from 'vitest'
import { copyText } from './clipboard'

const originalClipboard = Object.getOwnPropertyDescriptor(navigator, 'clipboard')

function setClipboard(value) {
    Object.defineProperty(navigator, 'clipboard', {
        configurable: true,
        value
    })
}

afterEach(() => {
    vi.restoreAllMocks()
    if (originalClipboard) {
        Object.defineProperty(navigator, 'clipboard', originalClipboard)
    } else {
        delete navigator.clipboard
    }
    delete document.execCommand
    document.body.innerHTML = ''
})

describe('utils/clipboard copyText', () => {
    it('优先调用 navigator.clipboard.writeText', async () => {
        const writeText = vi.fn(async () => undefined)
        setClipboard({ writeText })
        const execCommand = vi.fn(() => true)
        document.execCommand = execCommand

        await expect(copyText('FERRY-101')).resolves.toBe(true)
        expect(writeText).toHaveBeenCalledWith('FERRY-101')
        expect(execCommand).not.toHaveBeenCalled()
    })

    it('异步剪贴板拒绝时使用 execCommand 回退并清理临时节点', async () => {
        const writeText = vi.fn(async () => {
            throw new Error('denied')
        })
        setClipboard({ writeText })
        const execCommand = vi.fn(() => true)
        document.execCommand = execCommand

        await expect(copyText('T-88')).resolves.toBe(true)
        expect(writeText).toHaveBeenCalledWith('T-88')
        expect(execCommand).toHaveBeenCalledWith('copy')
        expect(document.querySelector('textarea')).toBeNull()
    })

    it('两个通道都不可用或内容为空时返回 false', async () => {
        setClipboard(undefined)
        document.execCommand = vi.fn(() => false)

        await expect(copyText('123')).resolves.toBe(false)
        await expect(copyText('')).resolves.toBe(false)
        await expect(copyText(null)).resolves.toBe(false)
        expect(document.querySelector('textarea')).toBeNull()
    })
})
