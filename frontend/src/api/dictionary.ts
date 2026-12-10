import { request } from '@/api/http'
import { expectRecordArray, readField, readString } from '@/api/runtime'

export interface SubjectOption {
  code: string
  name: string
  category: string
  balanceDirection: string
}

export interface AuxValueOption {
  code: string
  name: string
}

export interface AuxDimensionOption {
  code: string
  name: string
  values: AuxValueOption[]
}

export async function getSubjects(): Promise<SubjectOption[]> {
  const data = await request<unknown>({ url: '/subject/list', method: 'GET' })
  return expectRecordArray(data, '科目字典').map((record) => ({
    code: readString(record, 'subjectCode', 'subject_code'),
    name: readString(record, 'subjectName', 'subject_name'),
    category: readString(record, 'category'),
    balanceDirection: readString(record, 'balanceDirection', 'balance_direction'),
  }))
}

export async function getAuxDimensions(): Promise<AuxDimensionOption[]> {
  const data = await request<unknown>({ url: '/aux/dimensions', method: 'GET' })
  return expectRecordArray(data, '辅助核算字典').map((record) => {
    const rawValues = readField(record, 'values')
    return {
      code: readString(record, 'dimensionCode', 'dimension_code'),
      name: readString(record, 'dimensionName', 'dimension_name'),
      values: Array.isArray(rawValues)
        ? expectRecordArray(rawValues, '辅助核算值').map((value) => ({
            code: readString(value, 'valueCode', 'value_code'),
            name: readString(value, 'valueName', 'value_name'),
          }))
        : [],
    }
  })
}
