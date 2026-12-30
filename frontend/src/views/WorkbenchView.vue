<script setup lang="ts">
import { useRouter } from 'vue-router';
import PageHeader from '@/components/PageHeader.vue';

const router = useRouter();

function goProjects(): void {
  void router.push({ name: 'projects' });
}
</script>

<template>
  <div class="workbench">
    <PageHeader
      title="工作台"
      subtitle="M1 阶段提供项目与企业档案维护能力，其余区块将在后续里程碑接入。"
    />

    <div class="workbench__grid">
      <el-card shadow="never">
        <template #header>
          <span class="workbench__card-title">项目与企业档案</span>
        </template>
        <p class="workbench__text">
          维护评估项目、填写企业档案（业态、规模、部门岗位、现有制度），后续的条款解读与整改建议会引用这些信息。
        </p>
        <el-button
          type="primary"
          @click="goProjects"
        >
          进入项目列表
        </el-button>
      </el-card>

      <el-card shadow="never">
        <template #header>
          <span class="workbench__card-title">M1 已完成能力</span>
        </template>
        <ul class="workbench__list">
          <li>账号登录、首次登录/重置后强制修改密码</li>
          <li>项目列表、筛选与分页，新建项目</li>
          <li>项目详情、编辑项目（版本冲突自动重载）</li>
          <li>企业档案维护与缺失要素提示</li>
        </ul>
      </el-card>
    </div>

    <el-card
      shadow="never"
      class="workbench__placeholder"
    >
      <p class="workbench__text">
        待复核 / 待补充 / 最近任务将在后续里程碑接入，当前不展示任何模拟数据。
      </p>
    </el-card>
  </div>
</template>

<style scoped>
.workbench__grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.workbench__card-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.workbench__text {
  margin: 0 0 16px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.workbench__list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 24px;
  color: var(--sa-text-secondary);
}

.workbench__placeholder {
  margin-top: 16px;
}
</style>
