import { beforeEach, describe, expect, it, vi } from 'vitest'

import { createRole, deleteRole, getCurrentIdentity, getPermissions, getRoles, getUsers, setRolePermissions, setUserRoles, updateRole } from '@/api/system'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('系统管理 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('用户仅保留白名单字段，敏感字段被丢弃', async () => {
    requestMock.mockResolvedValue([{ id: null, username: 'admin', password: 'hash-must-not-enter-model', status: 1 }])
    const users = await getUsers()
    expect(users[0]).toEqual({ id: null, username: 'admin', status: 1, registrationDate: '', lastLoginDate: '', roleIds: [] })
    expect(JSON.stringify(users)).not.toContain('hash-must-not-enter-model')
  })

  it('适配当前身份、角色 CSV 权限和权限清单', async () => {
    requestMock.mockResolvedValueOnce({ userId: 1, username: 'admin', roles: ['ADMIN'], permissions: ['ROLE_MANAGE'] })
    await expect(getCurrentIdentity()).resolves.toMatchObject({ userId: 1, roles: ['ADMIN'] })
    requestMock.mockResolvedValueOnce([{ id: 1, roleCode: 'ADMIN', roleName: '管理员', permissionIds: '1,2,3', status: 1 }])
    await expect(getRoles()).resolves.toMatchObject([{ permissionIds: [1, 2, 3] }])
    requestMock.mockResolvedValueOnce([{ id: 1, permCode: 'MENU_SYSTEM', permName: '系统管理', sort: 1 }])
    await expect(getPermissions()).resolves.toMatchObject([{ permCode: 'MENU_SYSTEM' }])
  })

  it('角色、权限和用户角色写请求使用约定请求体', async () => {
    requestMock.mockResolvedValue({})
    const payload = { roleCode: 'AUDITOR', roleName: '审计员', status: 1, remark: '只读审计' }
    await createRole(payload)
    await updateRole(2, payload)
    await setRolePermissions(2, [1, 2])
    await setUserRoles(1, [2])
    await deleteRole(2)
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/rbac/roles', method: 'POST', data: payload })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/rbac/roles/2', method: 'PUT', data: payload })
    expect(requestMock).toHaveBeenNthCalledWith(3, { url: '/rbac/roles/2/permissions', method: 'PUT', data: { permissionIds: [1, 2] } })
    expect(requestMock).toHaveBeenNthCalledWith(4, { url: '/rbac/users/1/roles', method: 'PUT', data: { roleIds: [2] } })
    expect(requestMock).toHaveBeenNthCalledWith(5, { url: '/rbac/roles/2', method: 'DELETE' })
  })
})
