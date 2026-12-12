import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface SystemUser {
  id: number | null
  username: string
  status: number
  registrationDate: string
  lastLoginDate: string
  roleIds: number[]
}

export interface SystemRole {
  id: number
  roleCode: string
  roleName: string
  remark: string
  status: number
  userCount: number
  permissionIds: number[]
  createTime: string
}

export interface SystemPermission {
  id: number
  permCode: string
  permName: string
  permType: string
  path: string
  sort: number
  status: number
}

export interface CurrentIdentity {
  userId: number
  username: string
  roles: string[]
  permissions: string[]
}

export interface RolePayload {
  roleCode: string
  roleName: string
  status: number
  remark: string
}

function numberValue(record: UnknownRecord, ...keys: string[]): number {
  return Number(readField(record, ...keys) ?? 0)
}

function idValue(record: UnknownRecord, ...keys: string[]): number | null {
  const value = Number(readField(record, ...keys))
  return Number.isFinite(value) ? value : null
}

function numberList(value: unknown): number[] {
  const values = Array.isArray(value) ? value : typeof value === 'string' ? value.split(',') : []
  return values.map(Number).filter(Number.isFinite)
}

export async function getUsers(): Promise<SystemUser[]> {
  const data = await request<unknown>({ url: '/user/getList', method: 'GET' })
  return expectRecordArray(data, '用户列表').map((record) => ({
    id: idValue(record, 'id'),
    username: readString(record, 'username'),
    status: numberValue(record, 'status'),
    registrationDate: readString(record, 'registrationDate'),
    lastLoginDate: readString(record, 'lastLoginDate'),
    roleIds: [],
  }))
}

export async function getCurrentIdentity(): Promise<CurrentIdentity> {
  const record = expectRecord(await request<unknown>({ url: '/rbac/me', method: 'GET' }), '当前身份')
  return {
    userId: numberValue(record, 'userId'),
    username: readString(record, 'username'),
    roles: Array.isArray(record.roles) ? record.roles.map(String) : [],
    permissions: Array.isArray(record.permissions) ? record.permissions.map(String) : [],
  }
}

export async function getRoles(): Promise<SystemRole[]> {
  const data = await request<unknown>({ url: '/rbac/roles', method: 'GET' })
  return expectRecordArray(data, '角色列表').map((record) => ({
    id: numberValue(record, 'id'),
    roleCode: readString(record, 'roleCode'),
    roleName: readString(record, 'roleName'),
    remark: readString(record, 'remark'),
    status: numberValue(record, 'status'),
    userCount: numberValue(record, 'userCount'),
    permissionIds: numberList(readField(record, 'permissionIds')),
    createTime: readString(record, 'createTime'),
  }))
}

export async function getPermissions(): Promise<SystemPermission[]> {
  const data = await request<unknown>({ url: '/rbac/permissions', method: 'GET' })
  return expectRecordArray(data, '权限清单').map((record) => ({
    id: numberValue(record, 'id'),
    permCode: readString(record, 'permCode'),
    permName: readString(record, 'permName'),
    permType: readString(record, 'permType'),
    path: readString(record, 'path'),
    sort: numberValue(record, 'sort'),
    status: numberValue(record, 'status'),
  }))
}

export async function getUserRoleIds(userId: number): Promise<number[]> {
  const data = await request<unknown>({ url: `/rbac/users/${userId}/roles`, method: 'GET' })
  if (!Array.isArray(data)) return []
  return data.map(Number).filter(Number.isFinite)
}

export function setUserRoles(userId: number, roleIds: number[]): Promise<unknown> {
  return request({ url: `/rbac/users/${userId}/roles`, method: 'PUT', data: { roleIds } })
}

export function createRole(payload: RolePayload): Promise<unknown> {
  return request({ url: '/rbac/roles', method: 'POST', data: payload })
}

export function updateRole(id: number, payload: RolePayload): Promise<unknown> {
  return request({ url: `/rbac/roles/${id}`, method: 'PUT', data: payload })
}

export function deleteRole(id: number): Promise<unknown> {
  return request({ url: `/rbac/roles/${id}`, method: 'DELETE' })
}

export function setRolePermissions(id: number, permissionIds: number[]): Promise<unknown> {
  return request({ url: `/rbac/roles/${id}/permissions`, method: 'PUT', data: { permissionIds } })
}
