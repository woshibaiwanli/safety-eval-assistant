// M8 Agent 关键流程验证脚本（对运行中的后端做端到端冒烟）
// 用法：SAE_SMOKE_PASSWORD=你的密码 node scripts/agent-smoke.mjs
// 环境变量：SAE_BASE（默认 http://localhost:8080）、SAE_SMOKE_USERNAME（默认 admin）、SAE_SMOKE_PASSWORD（必填，不要写进代码）
// 覆盖：工具注册目录 → ReAct（检索/规则/解读/台账/库外拒答）→ 会话记忆落库 → 运行状态与取消冲突 → AI 调用留痕。
// 备注：REAL 模式下连续高频调用可能触发上游限流（429），脚本内置退避重试一次（run 失败 SAE-AI-4002 时）。
const BASE = process.env.SAE_BASE || 'http://localhost:8080';
const SMOKE_USERNAME = process.env.SAE_SMOKE_USERNAME || 'admin';
const SMOKE_PASSWORD = process.env.SAE_SMOKE_PASSWORD || '';
if (!SMOKE_PASSWORD) { console.error('请设置 SAE_SMOKE_PASSWORD 环境变量（登录密码，不要写进脚本）'); process.exit(2); }
const jar = new Map();
let csrf = null;
const okCount = { n: 0 };
const failures = [];

function updCookies(res) {
  for (const c of (res.headers.getSetCookie ? res.headers.getSetCookie() : [])) {
    const [pair] = c.split(';');
    const i = pair.indexOf('=');
    const n = pair.slice(0, i).trim(), v = pair.slice(i + 1).trim();
    if (v === '') jar.delete(n); else jar.set(n, v);
  }
}
const cookieHeader = () => [...jar.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
async function refreshCsrf() {
  const res = await fetch(BASE + '/api/auth/csrf', { headers: jar.size ? { Cookie: cookieHeader() } : {} });
  updCookies(res);
  csrf = (await res.json()).token;
}
async function req(method, path, { body, headers } = {}) {
  const h = { ...(headers || {}) };
  if (method !== 'GET') {
    if (!csrf) await refreshCsrf();
    h['X-XSRF-TOKEN'] = csrf;
    jar.set('XSRF-TOKEN', csrf);
  }
  if (jar.size) h['Cookie'] = cookieHeader();
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(BASE + path, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body), redirect: 'manual' });
  updCookies(res);
  const ct = res.headers.get('content-type') || '';
  let json = null, text = '';
  if (ct.includes('json')) { text = await res.text(); try { json = JSON.parse(text); } catch { /* ignore */ } } else { text = await res.text(); }
  return { status: res.status, json, text, headers: res.headers };
}
function check(cond, msg, detail) {
  if (cond) { okCount.n++; console.log('  ✓ ' + msg); return true; }
  failures.push(msg + (detail ? ' :: ' + detail : ''));
  console.log('  ✗ ' + msg + (detail ? ' :: ' + detail : ''));
  return false;
}
const sleep = ms => new Promise(r => setTimeout(r, ms));
async function login(username, password) {
  jar.clear(); csrf = null;
  await refreshCsrf();
  let r = await req('POST', '/api/auth/login', { body: { username, password } });
  if (r.status !== 200) return false;
  await refreshCsrf();
  return true;
}
async function chatAndWait(message, sessionId, projectId, timeoutMs = 120000) {
  const body = { message };
  if (sessionId) body.sessionId = sessionId;
  if (projectId) body.projectId = projectId;
  const t0 = Date.now();
  const r = await req('POST', '/api/agent/chat', { body });
  if (r.status !== 202) return { error: `chat 应返回 202，实际 ${r.status}: ${(r.text || '').slice(0, 200)}` };
  const { sessionId: sid, runId } = r.json;
  while (Date.now() - t0 < timeoutMs) {
    const g = await req('GET', `/api/agent/runs/${runId}`);
    const st = g.json && g.json.state;
    if (['SUCCEEDED', 'FAILED', 'CANCELLED', 'MAX_STEPS'].includes(st)) {
      return { sessionId: sid, runId, run: g.json, wallMs: Date.now() - t0 };
    }
    await sleep(700);
  }
  return { sessionId: sid, runId, timeout: true };
}
async function chatAndWaitRetry(message, sessionId, projectId, timeoutMs = 120000) {
  await sleep(6000);
  let p = await chatAndWait(message, sessionId, projectId, timeoutMs);
  if (p.run && p.run.state === 'FAILED' && p.run.errorCode === 'SAE-AI-4002') {
    console.log('    [上游限流 429：等待 20s 后退避重试一次…]');
    await sleep(20000);
    p = await chatAndWait(message, sessionId, projectId, timeoutMs);
  }
  return p;
}
function brief(p) {
  const run = p.run;
  const steps = (run.steps || []).map(s => `${s.seq}.${s.action}${s.toolName ? `(${s.toolName},${s.toolSuccess ? 'ok' : 'FAIL'}${s.durationMs != null ? ',' + s.durationMs + 'ms' : ''})` : ''}：${(s.thought || s.errorMessage || s.observationSummary || '').slice(0, 60)}`);
  console.log(`    run#${run.runId} state=${run.state} steps=${run.stepCount} tokens=${run.totalTokens} model=${run.modelId} wall=${p.wallMs}ms`);
  for (const l of steps) console.log('    ' + l);
  if (run.answer) console.log('    answer: ' + run.answer.replace(/\s+/g, ' ').slice(0, 220));
  if (run.errorMessage) console.log('    error: ' + run.errorCode + ' / ' + run.errorMessage);
}
function toolNames(run) { return (run.steps || []).filter(s => s.action === 'TOOL_CALL').map(s => s.toolName); }
function findStep(run, tool) { return (run.steps || []).find(s => s.action === 'TOOL_CALL' && s.toolName === tool); }

async function main() {
  console.log('0) 健康检查与登录');
  for (let i = 0; i < 40; i++) { try { if ((await fetch(BASE + '/actuator/health')).ok) break; } catch { /* retry */ } await sleep(1000); }
  check(await login(SMOKE_USERNAME, SMOKE_PASSWORD), '管理员登录');

  console.log('1) 工具注册目录');
  let r = await req('GET', '/api/agent/tools');
  const tools = (r.json && r.json.items) || [];
  check(r.status === 200 && tools.length === 4, `GET /api/agent/tools → 4 个工具（${tools.map(t => t.name).join(', ')}）`);
  for (const t of tools) {
    check(typeof t.description === 'string' && t.description.length > 10 && Array.isArray(t.parameters) && t.parameters.length > 0, `工具 ${t.name} 有说明与参数 schema（${t.parameters.map(p => p.name + ':' + p.type + (p.required ? '!' : '')).join(', ')}）`);
  }

  console.log('2) 新会话：灭火器问题（ReAct：kb_search → final）');
  const p1 = await chatAndWait('风机机舱里的灭火器压力表看着不正常，平时也没人检查，该怎么处理？');
  if (p1.error || p1.timeout) { check(false, 'chat#1 执行完成', JSON.stringify(p1).slice(0, 300)); process.exit(1); }
  brief(p1);
  check(p1.run.state === 'SUCCEEDED', 'chat#1 运行 SUCCEEDED');
  const ks1 = findStep(p1.run, 'kb_search');
  check(!!ks1 && ks1.toolSuccess === true, '步骤含 kb_search 且成功');
  check(p1.run.answer && /SYN-LXFD/i.test(p1.run.answer), '最终答复引用了 SYN-LXFD 条款编号');
  check(/复核|参考/.test(p1.run.answer || ''), '答复包含“复核/参考”提示');
  check(p1.run.modelId === 'qwen-flash-2025-07-28' && p1.run.totalTokens > 0, `运行记录含真实模型与 token（model=${p1.run.modelId}, tokens=${p1.run.totalTokens}）`);
  const sessionId = p1.sessionId;

  console.log('3) 多轮会话记忆：同一会话追问规则与扣分');
  const p2 = await chatAndWaitRetry('那这个条款对应什么评分规则？扣分怎么算？', sessionId);
  if (p2.error || p2.timeout) { check(false, 'chat#2 执行完成', JSON.stringify(p2).slice(0, 300)); process.exit(1); }
  brief(p2);
  check(p2.run.state === 'SUCCEEDED', 'chat#2 运行 SUCCEEDED');
  const t2 = toolNames(p2.run);
  check(t2.includes('rule_lookup') || t2.includes('kb_search'), `chat#2 触发检索/规则工具（${t2.join(', ')}）`);
  check(/R-FIRE-001|固定分|评分规则|规则引擎/.test(p2.run.answer || ''), 'chat#2 答复涉及规则/计分口径');

  console.log('4) 会话详情：消息与运行均落库');
  r = await req('GET', `/api/agent/sessions/${sessionId}`);
  check(r.status === 200, 'GET 会话详情 200');
  const msgs = (r.json && r.json.messages) || [];
  const runs = (r.json && r.json.runs) || [];
  check(msgs.length >= 4 && msgs.some(m => m.role === 'USER') && msgs.some(m => m.role === 'ASSISTANT'), `消息持久化（USER+ASSISTANT 共 ${msgs.length} 条）`);
  check(runs.length >= 2, `运行记录持久化（${runs.length} 条 run）`);
  const msgRunIds = msgs.filter(m => m.role === 'ASSISTANT' && m.runId).map(m => m.runId);
  check(msgRunIds.length >= 2, 'ASSISTANT 消息关联 runId（前端可按 runId 回看步骤）');

  console.log('5) 条款解读路径（kb_search → clause_interpret → final）');
  const p3 = await chatAndWaitRetry('解读一下 SYN-LXFD-04-001 的要求');
  if (p3.error || p3.timeout) { check(false, 'chat#3 执行完成', JSON.stringify(p3).slice(0, 300)); } else {
    brief(p3);
    check(p3.run.state === 'SUCCEEDED', 'chat#3 运行 SUCCEEDED');
    const t3 = toolNames(p3.run);
    check(t3.includes('clause_interpret'), `chat#3 调用 clause_interpret（工具序列：${t3.join(' → ')}）`);
    const ci = findStep(p3.run, 'clause_interpret');
    check(ci && ci.toolSuccess === true, 'clause_interpret 工具执行成功');
    check(/解读|要求|核查|复核/.test(p3.run.answer || ''), 'chat#3 答复含解读内容或复核提示');
  }

  console.log('6) 台账统计路径（ledger_stats）');
  const p4 = await chatAndWaitRetry('现在台账的扣分合计和已确认条数是多少？');
  if (p4.error || p4.timeout) { check(false, 'chat#4 执行完成', JSON.stringify(p4).slice(0, 300)); } else {
    brief(p4);
    check(p4.run.state === 'SUCCEEDED', 'chat#4 运行 SUCCEEDED');
    check(toolNames(p4.run).includes('ledger_stats'), `chat#4 调用 ledger_stats（工具序列：${toolNames(p4.run).join(' → ')}）`);
    check(/合计|已确认|条/.test(p4.run.answer || ''), 'chat#4 答复含台账统计数字');
  }

  console.log('7) 库外问题：如实说明无依据');
  const p5 = await chatAndWaitRetry('煤矿瓦斯抽采达标评判怎么做？');
  if (p5.error || p5.timeout) { check(false, 'chat#5 执行完成', JSON.stringify(p5).slice(0, 300)); } else {
    brief(p5);
    check(p5.run.state === 'SUCCEEDED', 'chat#5 运行 SUCCEEDED');
    check(/未.*(检索到|找到|依据)|不足|无.*依据/.test(p5.run.answer || ''), 'chat#5 答复明确说明未检索到依据');
    check(!/SYN-LXFD-\d{2}-\d{3}/.test(p5.run.answer || '') || /未/.test(p5.run.answer || ''), 'chat#5 未编造条款号（或仅出现在“未找到”语境）');
  }

  console.log('8) 运行状态与审计/调用留痕');
  const fin = await req('GET', `/api/agent/runs/${p1.runId}`);
  check(fin.status === 200 && fin.json.state === 'SUCCEEDED' && (fin.json.steps || []).length >= 2, '运行详情可回看（状态+步骤）');
  r = await req('POST', `/api/agent/runs/${p1.runId}/cancel`, { body: {} });
  check(r.status === 409 && r.json && r.json.code === 'SAE-AGENT-2002', '已结束运行取消 → 409 SAE-AGENT-2002');
  r = await req('GET', '/api/ai/calls?purpose=AGENT_CHAT&pageSize=20');
  const calls = (r.json && r.json.items) || [];
  check(r.status === 200 && calls.length >= 2, `ai_call_log 有 AGENT_CHAT 记录（${calls.length} 条）`);
  check(calls.some(c => c.promptVersion === 'agent-react@v1' && c.modelName === 'qwen-flash-2025-07-28'), '调用记录含 promptVersion=agent-react@v1 与真实模型名');
  check(!(r.text || '').includes('sk-ws-'), 'AI 调用记录不泄露密钥');

  const total = okCount.n;
  console.log(`\n${failures.length === 0 ? 'SMOKE PASSED' : 'SMOKE FAILED'}: ${total} checks, ${failures.length} failures`);
  if (failures.length) { failures.forEach(f => console.log('  FAIL: ' + f)); process.exit(1); }
  console.log('新建的会话（可在 /agent 页面查看）：sessionId=' + sessionId);
}

main().catch(e => { console.error(e); process.exit(1); });
