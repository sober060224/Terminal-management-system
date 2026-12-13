export function changesOwnRole(profile, form) {
    return Boolean(profile && form && form.id === profile.id && form.role !== profile.role)
}
