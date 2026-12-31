import { createRouter, createWebHistory } from 'vue-router';
import { setUnauthorizedHandler } from '@/api/http';
import { useAuthStore } from '@/stores/auth';
import { safeRedirect } from '@/utils/redirect';
import type { Role } from '@/types';

declare module 'vue-router' {
  interface RouteMeta {
    /** 免登录页面：登录、403、404 */
    public?: boolean;
    title?: string;
    /** 需要具备的角色；ASSESSOR 访问由全局守卫重定向到 /403 */
    roles?: Role[];
  }
}

const APP_NAME = '安全评估助手';
/** 登录后默认落地页：智能助手（统一工作台入口） */
export const DEFAULT_HOME_PATH = '/agent';

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true, title: '登录' },
    },
    {
      path: '/',
      component: () => import('@/layouts/AppLayout.vue'),
      children: [
        // 根路径进入智能助手（统一工作台）
        { path: '', redirect: DEFAULT_HOME_PATH },
        // 旧入口重定向：已下线的重复页面不得 404
        { path: 'workbench', redirect: DEFAULT_HOME_PATH },
        { path: 'match', redirect: DEFAULT_HOME_PATH },
        { path: 'interpret', redirect: DEFAULT_HOME_PATH },
        {
          path: 'agent',
          name: 'agent',
          component: () => import('@/views/AgentView.vue'),
          meta: { title: '智能助手' },
        },
        {
          path: 'projects',
          name: 'projects',
          component: () => import('@/views/ProjectsView.vue'),
          meta: { title: '项目' },
        },
        {
          path: 'projects/:id',
          name: 'project-detail',
          component: () => import('@/views/ProjectDetailView.vue'),
          meta: { title: '项目详情' },
        },
        {
          path: 'kb',
          name: 'knowledge-base',
          component: () => import('@/views/KnowledgeBaseView.vue'),
          meta: { title: '标准知识库' },
        },
        {
          // 必须放在 kb/:docId 之前：旧检索测试页已下线，合并到知识库页的「索引管理」
          path: 'kb/retrieval-test',
          redirect: '/kb',
        },
        {
          // 必须放在 kb/:docId 之前，避免 versions 被当作 docId
          path: 'kb/versions/:versionId/review',
          name: 'version-review',
          component: () => import('@/views/VersionReviewView.vue'),
          meta: { title: '条款校对' },
        },
        {
          path: 'kb/:docId',
          name: 'document-detail',
          component: () => import('@/views/DocumentDetailView.vue'),
          meta: { title: '标准详情' },
        },
        {
          path: 'rules',
          name: 'rules',
          component: () => import('@/views/RulesView.vue'),
          // 规则库仅 ADMIN 可见/可进；ASSESSOR 访问由全局守卫重定向到 /403
          meta: { title: '评分规则库', roles: ['ADMIN'] },
        },
        {
          path: 'admin',
          name: 'system-admin',
          component: () => import('@/views/SystemAdminView.vue'),
          // 系统管理（用户管理 / AI 调用记录 / 审计日志）仅 ADMIN 可进；ASSESSOR 访问由全局守卫重定向到 /403
          meta: { title: '系统管理', roles: ['ADMIN'] },
        },
        {
          path: 'issues',
          name: 'issues',
          component: () => import('@/views/IssueWorkbenchView.vue'),
          meta: { title: '问题单' },
        },
        {
          path: 'issues/:id',
          name: 'issue-detail',
          component: () => import('@/views/IssueDetailView.vue'),
          meta: { title: '问题单详情' },
        },
        {
          path: 'ledger',
          name: 'ledger',
          component: () => import('@/views/LedgerView.vue'),
          meta: { title: '复核台账' },
        },
        {
          path: 'remediations/batch',
          name: 'remediation-batch',
          component: () => import('@/views/RemediationBatchView.vue'),
          // 批量整改（F4-2）：登录即可，必须放在 remediations/:id 之前
          meta: { title: '批量整改' },
        },
        {
          path: 'remediations/:id',
          name: 'remediation-detail',
          component: () => import('@/views/RemediationDetailView.vue'),
          // 整改方案（F4-1）：从问题单详情进入，不单独占菜单
          meta: { title: '整改方案' },
        },
      ],
    },
    {
      path: '/403',
      name: 'forbidden',
      component: () => import('@/views/ForbiddenView.vue'),
      meta: { public: true, title: '无访问权限' },
    },
    {
      path: '/404',
      name: 'not-found',
      component: () => import('@/views/NotFoundView.vue'),
      meta: { public: true, title: '页面不存在' },
    },
    {
      // 未匹配的路径直接渲染 404，保留原 URL 便于用户反馈
      path: '/:pathMatch(.*)*',
      component: () => import('@/views/NotFoundView.vue'),
      meta: { public: true, title: '页面不存在' },
    },
  ],
});

router.beforeEach(async (to) => {
  document.title = to.meta.title ? `${to.meta.title} · ${APP_NAME}` : APP_NAME;
  const auth = useAuthStore();

  if (to.meta.public) {
    if (to.name === 'login') {
      // 已登录用户访问登录页直接送回站内，先确认一次登录态
      if (!auth.loaded) {
        await auth.fetchMe();
      }
      if (auth.user) {
        const redirect = safeRedirect(to.query.redirect);
        return { path: redirect ?? DEFAULT_HOME_PATH };
      }
    }
    return true;
  }

  if (!auth.loaded) {
    await auth.fetchMe();
  }
  if (!auth.user) {
    return { name: 'login', query: { redirect: to.fullPath } };
  }
  const requiredRoles = to.meta.roles;
  if (requiredRoles && requiredRoles.length > 0) {
    const allowed = requiredRoles.some((role) => auth.user?.roles.includes(role));
    if (!allowed) {
      return { name: 'forbidden' };
    }
  }
  // mustChangePassword 不在这里拦截：进入布局后由不可关闭的改密对话框处理，避免路由死循环
  return true;
});

// 401 统一处理：清本地状态并带 redirect 回登录页（避免在 http.ts 里直接依赖 store/router）
setUnauthorizedHandler(() => {
  const auth = useAuthStore();
  auth.resetLocal();
  const current = router.currentRoute.value;
  if (current.name === 'login') {
    return;
  }
  void router.replace({ name: 'login', query: { redirect: current.fullPath } });
});

export default router;
