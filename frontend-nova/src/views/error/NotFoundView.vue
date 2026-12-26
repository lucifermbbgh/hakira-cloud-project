<template>
  <div class="page-stack">
    <div class="nova-panel data-state">
      <span class="kicker">ERROR / 404</span>
      <h1>坐标不存在</h1>
      <p>当前地址没有对应的 NOVA 工作区。</p>
      <el-button type="primary" @click="$router.push('/today')">返回今日决策台</el-button>
    </div>
  </div>
</template>
