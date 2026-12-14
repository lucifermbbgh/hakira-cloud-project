<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()
</script>

<template>
  <main class="not-found">
    <el-result icon="warning" title="404" sub-title="访问的页面不存在或已移除">
      <template #extra>
        <el-button type="primary" @click="router.push('/dashboard')">返回驾驶舱</el-button>
      </template>
    </el-result>
  </main>
</template>
