function fallbackCopy(text) {
    if (typeof document === 'undefined' || !document.body) return false
    const textarea = document.createElement('textarea')
    textarea.value = text
    textarea.setAttribute('readonly', '')
    textarea.setAttribute('aria-hidden', 'true')
    textarea.style.position = 'fixed'
    textarea.style.top = '-9999px'
    textarea.style.left = '-9999px'
    textarea.style.opacity = '0'
    const previousFocus = document.activeElement
    document.body.appendChild(textarea)
    let copied = false
    try {
        textarea.focus()
        textarea.select()
        if (typeof textarea.setSelectionRange === 'function') {
            textarea.setSelectionRange(0, textarea.value.length)
        }
        copied = typeof document.execCommand === 'function'
            && document.execCommand('copy')
    } catch {
        copied = false
    } finally {
        textarea.remove()
        if (previousFocus && typeof previousFocus.focus === 'function') {
            previousFocus.focus()
        }
    }
    return copied
}

/** 优先使用异步剪贴板 API，不可用或被拒绝时回退到 execCommand。 */
export async function copyText(text) {
    const value = text === null || text === undefined ? '' : String(text)
    if (!value) return false
    try {
        if (typeof navigator !== 'undefined'
            && navigator.clipboard
            && typeof navigator.clipboard.writeText === 'function') {
            await navigator.clipboard.writeText(value)
            return true
        }
    } catch {
        // 浏览器权限或页面上下文不允许时继续走兼容回退
    }
    return fallbackCopy(value)
}
