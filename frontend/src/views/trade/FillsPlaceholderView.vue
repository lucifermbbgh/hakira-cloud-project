<template>
  <section>
    <div class="page-header"><div><h1>成交记录</h1><p>成交号、成交时间、方向、价格、数量及费用</p></div></div>
    <el-card class="panel-card" shadow="never">
      <el-empty description="成交查询接口 GET /trade/fills 尚未提供">
        <el-alert title="现有 POST /trade/fills 是成交记账写入接口，本页不会将其用于查询。" type="info" :closable="false" show-icon />
      </el-empty>
    </el-card>
  </section>
</template>
