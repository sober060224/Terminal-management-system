export function evaluatePasswordStrength(password) {
    if (typeof password !== 'string' || password.length === 0) {
        return { level: 0, key: 'empty', label: '' }
    }

    const classes = [
        /[a-z]/.test(password),
        /[A-Z]/.test(password),
        /\d/.test(password),
        /[^A-Za-z0-9]/.test(password)
    ].filter(Boolean).length

    if (password.length < 6 || (classes === 1 && password.length < 10)) {
        return { level: 1, key: 'weak', label: '弱' }
    }
    if (
        (password.length >= 10 && classes >= 3) ||
        (password.length >= 12 && classes >= 2)
    ) {
        return { level: 3, key: 'strong', label: '强' }
    }
    return { level: 2, key: 'medium', label: '中' }
}
