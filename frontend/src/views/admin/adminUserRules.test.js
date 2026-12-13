import { describe, expect, it } from 'vitest'
import { changesOwnRole } from './adminUserRules'

const profile = { id: 1, role: 'ADMIN' }

describe('changesOwnRole', () => {
    it('detects changing the current account role', () => {
        expect(changesOwnRole(profile, { id: 1, role: 'SELLER' })).toBe(true)
    })

    it('ignores unchanged role, other users and missing profile', () => {
        expect(changesOwnRole(profile, { id: 1, role: 'ADMIN' })).toBe(false)
        expect(changesOwnRole(profile, { id: 2, role: 'SELLER' })).toBe(false)
        expect(changesOwnRole(null, { id: 1, role: 'SELLER' })).toBe(false)
    })
})
