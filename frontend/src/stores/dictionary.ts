import { ref } from 'vue'
import { defineStore } from 'pinia'

import { getAuxDimensions, getSubjects } from '@/api/dictionary'
import type { AuxDimensionOption, SubjectOption } from '@/api/dictionary'
import { getErrorMessage } from '@/api/result'

export const useDictionaryStore = defineStore('dictionary', () => {
  const subjects = ref<SubjectOption[]>([])
  const auxDimensions = ref<AuxDimensionOption[]>([])
  const loading = ref(false)
  const loaded = ref(false)
  const error = ref('')

  async function load(force = false): Promise<void> {
    if (loading.value || (loaded.value && !force)) return
    loading.value = true
    error.value = ''
    try {
      const [subjectData, auxData] = await Promise.all([getSubjects(), getAuxDimensions()])
      subjects.value = subjectData
      auxDimensions.value = auxData
      loaded.value = true
    } catch (reason) {
      error.value = getErrorMessage(reason)
      throw reason
    } finally {
      loading.value = false
    }
  }

  return { subjects, auxDimensions, loading, loaded, error, load }
})
