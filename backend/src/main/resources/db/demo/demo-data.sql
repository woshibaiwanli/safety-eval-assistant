-- ============================================================================
-- 合成演示数据（demo-data.sql）—— 由生成脚本产出，请勿手工逐条修改。
--
-- 重要声明：
--   1. 本文件全部内容为演示用合成数据：标准题录、条款正文、评分规则、企业档案与项目
--      均为自拟，不抄录任何真实法规、标准或企业内部制度原文，也不对应任何真实企业；
--   2. 条款 anchors 中的 page / charStart / charEnd 是合成锚点，不是真实 PDF 解析偏移
--      （合成数据无源文件，fileId 为 null）；
--   3. text_hash 为条款正文规范化（换行统一为 LF、去首尾空白）后的 SHA-256 十六进制小写，
--      与后端 kb.domain.TextHashing.sha256Hex(normalizeClauseText(text)) 算法一致；
--   4. 每条条款正文 60–200 字（BMP 内字符，PG char_length 与 Java String.length 相等），
--      故按切片口径（<=300 字整条 1 个 chunk）每条恰好 1 个 kb_chunk：
--      chunk_no=1、char_start=0、char_end=char_length(text_content)、token_count=char_length；
--   5. 脚本幂等：开头按演示自然键硬删旧演示数据后重建，可重复执行。
--      删除顺序按外键依赖：kb_chunk_embedding -> kb_chunk -> scoring_rule（引用条款/版本）
--      -> kb_clause -> standard_version -> standard_document -> project -> enterprise_profile。
--   6. 仅使用普通单引号字符串字面量与 ::jsonb 转换，不使用美元引用/psql 元命令。
--
-- 统计：标准 1 个、版本 1 个、条款 44 条（01:6 02:8 03:8 04:8 05:8 06:6）、切片 44 个、规则 3 条、企业档案 1 份、项目 1 个。
-- 条款 mandatory 分布：MANDATORY=43，RECOMMENDED=1，UNSPECIFIED=0
-- ============================================================================

-- ---------- 1. 清理旧演示数据（按自然键硬删，仅限演示键） ----------
DELETE FROM kb_chunk_embedding WHERE chunk_id IN (SELECT c.id FROM kb_chunk c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026');
DELETE FROM kb_chunk WHERE standard_version_id IN (SELECT v.id FROM standard_version v JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026');
DELETE FROM scoring_rule WHERE rule_code IN ('R-FIRE-001', 'R-FIRE-002', 'R-STEP-001');
DELETE FROM kb_clause WHERE document_id IN (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026');
DELETE FROM standard_version WHERE document_id IN (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026');
DELETE FROM standard_document WHERE standard_no = 'SYN-LXFD-2026';
DELETE FROM project WHERE code = 'SYN-WIND-001';
DELETE FROM enterprise_profile WHERE company_name = '示范陆上风电场（合成）' AND NOT EXISTS (SELECT 1 FROM project p WHERE p.enterprise_profile_id = enterprise_profile.id);

-- ---------- 2. 标准题录（自定义标准：未官方核验） ----------
INSERT INTO standard_document
    (name, standard_no, issuing_body, publish_date, effective_date, standard_level, industry_code,
     scope, source_url, source_type, lifecycle_state, effect_status, is_custom_unverified, created_by, updated_by)
VALUES
    ('陆上风电评估演示标准（合成）', 'SYN-LXFD-2026', '演示数据编制组（合成）', DATE '2026-01-01', DATE '2026-02-01', 'DEMO', 'WIND_POWER',
     '适用于陆上风电场安全评估演示（合成数据，非真实标准）', '', 'CUSTOM', 'PUBLISHED', 'EFFECTIVE', true,
     (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));

-- ---------- 3. 标准版本（V1.0，已发布且为当前版本；合成数据视为已完成解析） ----------
INSERT INTO standard_version
    (document_id, version_label, version_no, effect_status, is_current, is_custom_unverified, effective_date,
     reviewer_name, reviewer_date, published_note, parse_state, published_at, published_by,
     published_clause_count, snapshot, index_version, chunk_count, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'V1.0（合成）', 1, 'EFFECTIVE', true, true, DATE '2026-02-01',
     '演示编制组（合成）', DATE '2026-01-15', '合成演示数据导入', 'PARSED', now(), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1),
     44, '{"synthetic":true,"note":"合成演示数据"}'::jsonb, 'kb-demo-v1', 44, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));

-- ---------- 4. 条款（44 条，6 章；每条 1 个合成锚点，页 = (sort_no-1)/4+1） ----------
-- SYN-LXFD-01-001 目的与适用范围（总则，正文 138 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-001', 'SYN-LXFD-01-001', '目的与适用范围', '为规范陆上风电场安全评估工作，统一评估尺度与隐患判定口径，制定本演示标准。本标准适用于陆上风电场运行、检修及改造阶段的安全评估活动，覆盖安全管理、设备设施、消防与应急、作业安全和职业健康等方面，评估人员应依照本标准逐条核对并记录结果。本文件为合成演示数据，不代表任何真实标准。', 'd60d53427f21b603bca87221bc195a92bff2b05ebc6796b32e341193443351bf', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":1,"charStart":100,"charEnd":238,"clauseNoPath":"SYN-LXFD-01-001","fileId":null}]'::jsonb, 'CURRENT', 1, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-01-002 评估原则（总则，正文 107 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-002', 'SYN-LXFD-01-002', '评估原则', '安全评估应坚持实事求是、客观公正的原则，以现场查证、记录查阅和人员访谈获得的证据为依据。评估人员不得以主观推测代替客观证据，不得编造、篡改或漏记检查发现的问题，评估结论应明确对应条款与事实描述，做到可追溯、可复核。', 'a712c1cbb0614123baae93801dae39bdfe577db8b2842c33374015191262d5f7', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":1,"charStart":200,"charEnd":307,"clauseNoPath":"SYN-LXFD-01-002","fileId":null}]'::jsonb, 'CURRENT', 2, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-01-003 术语和定义（总则，正文 111 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-003', 'SYN-LXFD-01-003', '术语和定义', '本演示标准所称隐患，是指可能导致人员伤害、设备损坏或环境影响的设施缺陷、管理缺失和作业违章。所称重大问题，是指可能直接导致人身伤亡或大面积停机的事故隐患。评估过程中使用的术语，除本演示标准另有说明外，均应按照前款定义理解。', '0ea3246a098e8741c8c4a8d795e89ed3b5d66201ef1af498df10558ceff20793', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":1,"charStart":300,"charEnd":411,"clauseNoPath":"SYN-LXFD-01-003","fileId":null}]'::jsonb, 'CURRENT', 3, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-01-004 评估程序（总则，正文 122 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-004', 'SYN-LXFD-01-004', '评估程序', '安全评估应按资料准备、现场检查、问题汇总、规则计分和报告编制五个阶段实施。评估前应成立评估组并明确分工，现场检查应覆盖全部评估范围和重点部位，问题汇总应与被评估单位交换意见，规则计分应由评估人员依据评分规则库确定，报告应如实反映评估过程与结论。', 'e03914ef7e3075bc79a7e4a0d0cf5160478ddfe6b96aeb23f8c316ad5e8933fb', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":1,"charStart":400,"charEnd":522,"clauseNoPath":"SYN-LXFD-01-004","fileId":null}]'::jsonb, 'CURRENT', 4, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-01-005 证据与记录要求（总则，正文 109 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-005', 'SYN-LXFD-01-005', '证据与记录要求', '评估过程中形成的检查表、照片、影像、访谈记录和资料复制件等证据，应统一编号并注明来源、时间和提供人。证据材料应做到一问题一证据，确保问题描述与证据内容相互对应。未经被评估单位确认的口头说明，不得单独作为判定问题的依据。', 'a5cca7841a76fcf645690d94ddba5159f174e181a2b80e002ec96cc4ce16e9ba', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":2,"charStart":500,"charEnd":609,"clauseNoPath":"SYN-LXFD-01-005","fileId":null}]'::jsonb, 'CURRENT', 5, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-01-006 评分与结果应用（总则，正文 113 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-01-006', 'SYN-LXFD-01-006', '评分与结果应用', '评估得分应根据评分规则库逐条计算，固定分规则按数量累计并执行单条上限，区间分规则应由评估人员在区间内根据情节轻重合理取值并说明理由，阶梯分规则按出现次数分档计分。评估结果应形成问题清单和整改建议，并反馈被评估单位用于闭环整改。', '44987a1d87cf86197d08cf71f246b11dee5b0f3055ef412d0558b7ade74a214d', 1,
     'MANDATORY', 'WIND_POWER', '["总则"]'::jsonb, '[{"page":2,"charStart":600,"charEnd":713,"clauseNoPath":"SYN-LXFD-01-006","fileId":null}]'::jsonb, 'CURRENT', 6, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-001 安全培训记录（安全管理，正文 110 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-001', 'SYN-LXFD-02-001', '安全培训记录', '新入场人员应完成场站级、部门级和班组级三级安全教育，经考核合格后方可上岗作业。场站应建立培训记录台账，如实记录培训时间、内容、讲师和考核结果，并保存培训签到与试卷资料。未完成三级安全教育的人员，不得安排进入生产现场作业。', '4a0db87ecd8206f0dda708cf26b8d8f44057eef9299fb4700d23cf428df43a17', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":2,"charStart":700,"charEnd":810,"clauseNoPath":"SYN-LXFD-02-001","fileId":null}]'::jsonb, 'CURRENT', 7, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-002 安全生产责任制（安全管理，正文 111 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-002', 'SYN-LXFD-02-002', '安全生产责任制', '场站应建立覆盖场长、安全员、值班员和检修工等岗位的安全生产责任制，明确各岗位的安全职责、权限和考核标准。安全生产责任制应经场站负责人批准后发布，每年至少评审一次，岗位调整或设备改造后应及时修订，并组织相关人员学习签字确认。', 'd3c0c053ad9fd2a9b6286358b424dca532e99e3f0603312552f3fe81589d7a6b', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":2,"charStart":800,"charEnd":911,"clauseNoPath":"SYN-LXFD-02-002","fileId":null}]'::jsonb, 'CURRENT', 8, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-003 安全生产投入（安全管理，正文 104 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-003', 'SYN-LXFD-02-003', '安全生产投入', '场站应保障安全生产费用足额提取和专款专用，优先用于消防器材更新、个体防护用品配备、安全标志设置、隐患治理和应急物资储备。安全生产费用应建立使用台账，如实记录支出项目、金额和用途，不得挪作与安全生产无关的支出。', '47ded6ab7bd09cd8ed22cfdc66a53941fead9131ab8969e3b0cb64232fd5f4e9', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":3,"charStart":900,"charEnd":1004,"clauseNoPath":"SYN-LXFD-02-003","fileId":null}]'::jsonb, 'CURRENT', 9, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-004 相关方管理（安全管理，正文 110 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-004', 'SYN-LXFD-02-004', '相关方管理', '进入场站从事施工、检修、保洁和设备安装等作业的外来单位，应具备相应资质并与场站签订安全管理协议，明确双方安全责任。外来作业人员入场前应接受安全告知和风险交底，作业过程应由场站指定专人进行监督检查，发现违章作业应立即制止。', '23d4d1e402c5403dd24d2a2d6abc9ef9f788406b8f323f4b7ef7f06bc710c8e1', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":3,"charStart":1000,"charEnd":1110,"clauseNoPath":"SYN-LXFD-02-004","fileId":null}]'::jsonb, 'CURRENT', 10, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-005 隐患排查治理（安全管理，正文 114 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-005', 'SYN-LXFD-02-005', '隐患排查治理', '场站应建立隐患排查治理制度，定期组织综合检查、专项检查和日常巡查，对发现的隐患实行登记、评估、整改、验收和销号全过程管理。能够立即整改的隐患应立即消除，暂时不能整改的应制定整改方案并落实临时管控措施，重大隐患应向场站负责人报告。', '46c0b2c9b56d5786f72d21e93ceff251a3cfff553f3fb9b612b7f93cbccdd63a', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":3,"charStart":1100,"charEnd":1214,"clauseNoPath":"SYN-LXFD-02-005","fileId":null}]'::jsonb, 'CURRENT', 11, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-006 安全会议与交底（安全管理，正文 111 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-006', 'SYN-LXFD-02-006', '安全会议与交底', '场站应定期召开安全生产例会，分析安全形势、通报隐患整改情况并部署下一阶段重点工作，会议应形成纪要并留存签到记录。每日班前会应对当班作业任务进行安全交底，说明作业风险、防控措施和应急处置要求，交底情况应记录并由参加人员签字。', 'eb1d61bc5d9faec9693b12f34102a9c25c99b9ffeeec9480f9b958ef8e1832df', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":3,"charStart":1200,"charEnd":1311,"clauseNoPath":"SYN-LXFD-02-006","fileId":null}]'::jsonb, 'CURRENT', 12, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-007 变更管理（安全管理，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-007', 'SYN-LXFD-02-007', '变更管理', '设备改造、工艺调整、人员岗位变动或管理制度修订时，场站应开展变更风险评估，识别变更可能带来的新风险并制定控制措施。变更实施前应对相关人员进行培训和告知，变更完成后应组织验收，确认安全措施有效后方可投入正常运行，变更资料应归档保存。', '320f34b5c4f4fdf433e825d481d6586eba85071a9eb27d59db21760601733664', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":4,"charStart":1300,"charEnd":1415,"clauseNoPath":"SYN-LXFD-02-007","fileId":null}]'::jsonb, 'CURRENT', 13, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-02-008 安全绩效考核（安全管理，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-02-008', 'SYN-LXFD-02-008', '安全绩效考核', '场站应将安全生产目标完成情况、隐患整改及时率和违章行为纳入岗位绩效考核，考核结果应与奖惩挂钩。对及时发现并报告重大隐患、有效避免事故的人员应给予奖励；对违章指挥、违章作业和违反劳动纪律的行为，应按照场站管理制度进行处理并记录在案。', '2b15153223aa0223e9072347cd232be66ef1193e72eb992dea64e9b5ed9a29b5', 1,
     'MANDATORY', 'WIND_POWER', '["安全管理"]'::jsonb, '[{"page":4,"charStart":1400,"charEnd":1515,"clauseNoPath":"SYN-LXFD-02-008","fileId":null}]'::jsonb, 'CURRENT', 14, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-001 设备定期巡视（设备设施，正文 111 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-001', 'SYN-LXFD-03-001', '设备定期巡视', '变配电设备、箱式变压器和风力发电机组应按规定的周期开展巡视检查，巡视应覆盖外观、温度、油位、声响和接地状态等项目。巡视人员应如实填写巡视记录，发现渗漏、异响、过热或绝缘异常等情况，应及时上报并跟踪处置，不得让设备带病运行。', 'a77efb67b1546951cbe3dcf2e92388807088e1283ca0278fde1ce90a482e1371', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":4,"charStart":1500,"charEnd":1611,"clauseNoPath":"SYN-LXFD-03-001","fileId":null}]'::jsonb, 'CURRENT', 15, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-002 风力发电机组防护（设备设施，正文 119 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-002', 'SYN-LXFD-03-002', '风力发电机组防护', '风力发电机组应保持塔筒门、机舱盖板、轮毂导流罩和各处检修孔口的锁闭与密封完好，塔筒爬梯、助爬器和防坠落装置应齐全有效。机组急停按钮、偏航与变桨系统的安全保护功能应定期试验，试验发现保护失效的，应立即停机并查明原因，故障排除后方可恢复运行。', 'da5c0640f5c18cc30ffbc06ef754f55e6800b08c4873ca98c8951389720a2204', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":4,"charStart":1600,"charEnd":1719,"clauseNoPath":"SYN-LXFD-03-002","fileId":null}]'::jsonb, 'CURRENT', 16, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-003 箱式变压器管理（设备设施，正文 110 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-003', 'SYN-LXFD-03-003', '箱式变压器管理', '箱式变压器应安装在基础稳固、排水通畅的位置，围栏、警示标识和锁具应保持完好，周围不得堆放易燃物品和杂物。运维人员应定期检查油温、油位、呼吸器和接地装置，发现渗漏油、异响或温升异常时，应及时按照规定程序停运检查并做好记录。', '114df78ceb20ac6e515d77d52d42b51181f30bf259614b1f1115f14533cf6a42', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":5,"charStart":1700,"charEnd":1810,"clauseNoPath":"SYN-LXFD-03-003","fileId":null}]'::jsonb, 'CURRENT', 17, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-004 升压站配电装置（设备设施，正文 110 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-004', 'SYN-LXFD-03-004', '升压站配电装置', '升压站配电室内的开关柜、母线和电缆应保持清洁干燥，柜内加热除湿装置应运行正常，防小动物挡板和孔洞封堵应完整。配电室应配置绝缘垫、绝缘手套和验电器等安全工器具，并定期送检。严禁在带电设备附近存放杂物或使用未经检验的工器具。', 'f74c1cd39a540a7fe85fa345ccda5227ab73ff4bb3d26d322c7b8e304d63a675', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":5,"charStart":1800,"charEnd":1910,"clauseNoPath":"SYN-LXFD-03-004","fileId":null}]'::jsonb, 'CURRENT', 18, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-005 接地与防雷（设备设施，正文 114 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-005', 'SYN-LXFD-03-005', '接地与防雷', '风力发电机组、箱式变压器、升压站构架和电缆金属护层应可靠接地，接地电阻应满足设计要求并定期检测。场站应在雷雨季节前完成防雷装置检查，对接闪器、引下线和浪涌保护器发现锈蚀、断股或失效的，应及时修复或更换，检测和维修记录应存档备查。', '4214e895c77e9123c6845181290fa5d04f17351548369cf629a076b25a54ced6', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":5,"charStart":1900,"charEnd":2014,"clauseNoPath":"SYN-LXFD-03-005","fileId":null}]'::jsonb, 'CURRENT', 19, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-006 安全标志与警戒（设备设施，正文 113 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-006', 'SYN-LXFD-03-006', '安全标志与警戒', '场站应在升压站入口、配电室、油品存放间和风机塔筒入口等部位设置明显的安全警示标志，标明禁止、警告、指令和提示信息。设备检修期间应设置警戒区域和围栏，并悬挂标示牌，未经作业负责人许可，无关人员不得进入警戒区域或擅自移动安全标志。', '528581df64d233cef24c0dee84c5af9aaceee287b7064b79c29bfd626a6c2193', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":5,"charStart":2000,"charEnd":2113,"clauseNoPath":"SYN-LXFD-03-006","fileId":null}]'::jsonb, 'CURRENT', 20, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-007 特种设备与工器具（设备设施，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-007', 'SYN-LXFD-03-007', '特种设备与工器具', '起重机、高空作业车、升降平台等特种设备应定期检验并在有效期内使用，操作人员应持证上岗。绝缘工器具、安全带、安全绳和脚扣等安全工器具应按照周期送检或试验，建立台账并记录检验结果。超期未检、试验不合格或外观损坏的工器具，严禁发放使用。', '26de45abd86dd2ea12a72eb29556758838940d05467c35e38120aa7982258fa5', 1,
     'MANDATORY', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":6,"charStart":2100,"charEnd":2215,"clauseNoPath":"SYN-LXFD-03-007","fileId":null}]'::jsonb, 'CURRENT', 21, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-03-008 设备标识管理（设备设施，正文 108 字，RECOMMENDED）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-03-008', 'SYN-LXFD-03-008', '设备标识管理', '场站宜在风力发电机组、箱式变压器和配电柜的显著位置设置设备标识牌，标明设备名称、编号与责任人。标识牌宜保持字迹清晰、固定牢固，出现褪色、破损或信息变更时宜及时更换，设备编号宜与运行台账和生产管理系统中的数据保持一致。', 'cb1a93f73ab84d79be5c90758ff1e1fb62b52adfa9ede35230c7997e34dd8c2a', 1,
     'RECOMMENDED', 'WIND_POWER', '["设备设施"]'::jsonb, '[{"page":6,"charStart":2200,"charEnd":2308,"clauseNoPath":"SYN-LXFD-03-008","fileId":null}]'::jsonb, 'CURRENT', 22, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-001 风机机舱灭火器配置与检查（消防与应急，正文 104 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-001', 'SYN-LXFD-04-001', '风机机舱灭火器配置与检查', '每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。场站应明确灭火器的检查周期，每次检查应核对压力指示与外观状态，发现压力异常、软管老化或超过检定有效期的，应记录并立即更换处置。', 'e7f2cb72546fc1fd45b3bcf7f6b856fe21c5aefc41acb9d19c16ac55115cf962', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":6,"charStart":2300,"charEnd":2404,"clauseNoPath":"SYN-LXFD-04-001","fileId":null}]'::jsonb, 'CURRENT', 23, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-002 消防设施年度检查（消防与应急，正文 113 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-002', 'SYN-LXFD-04-002', '消防设施年度检查', '场站应将消防设施纳入年度检查计划，检查范围应覆盖灭火器、消防栓、火灾报警装置、应急照明及疏散指示等设施，并留存检查记录与问题整改记录。检查发现设施缺失、损坏或功能失效的，应立即组织维修或补充配置，整改完成前应落实临时防控措施。', '6bea71ba29d1dc996a1d39135e7bdfc0e235e0b78d72ac6fa009b584cabbb1b3', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":6,"charStart":2400,"charEnd":2513,"clauseNoPath":"SYN-LXFD-04-002","fileId":null}]'::jsonb, 'CURRENT', 24, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-003 应急演练（消防与应急，正文 117 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-003', 'SYN-LXFD-04-003', '应急演练', '场站应按照年度应急演练计划，定期组织火灾、触电、高处坠落和风机故障等场景的应急演练，并做好演练记录与影像资料留存。每次演练结束后，应对照预案评估响应速度、处置措施和物资保障情况，形成评估报告，对暴露出的问题应明确整改责任人和完成时限。', '23e00bc6ae5c66d591e613b9033a498c619b048497ac26b2d7edec73ef038cc6', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":7,"charStart":2500,"charEnd":2617,"clauseNoPath":"SYN-LXFD-04-003","fileId":null}]'::jsonb, 'CURRENT', 25, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-004 消防通道与疏散（消防与应急，正文 110 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-004', 'SYN-LXFD-04-004', '消防通道与疏散', '升压站、配电室、控制室和库房等场所应保持消防通道和安全出口畅通，通道内不得堆放设备、材料和杂物，安全出口不得上锁或封堵。疏散指示标志和应急照明应保持完好，每月至少试验一次，发现灯具不亮或指示方向错误的，应及时修复或更换。', 'b7128aacd7aba02cb735a1ec7b7a629f201bceb9b4bed50b8a099878cd00f047', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":7,"charStart":2600,"charEnd":2710,"clauseNoPath":"SYN-LXFD-04-004","fileId":null}]'::jsonb, 'CURRENT', 26, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-005 动火作业管理（消防与应急，正文 116 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-005', 'SYN-LXFD-04-005', '动火作业管理', '在升压站、配电室、油品存放间、风机机舱及塔筒内进行电焊、气割等动火作业前，应办理动火作业票，清除作业区域及周边的可燃物，并配备足够数量的灭火器材。动火作业应设专人监护，作业结束后应检查现场确认无残留火种，监护人在确认安全后方可离开。', '2fc2967de01a424e0ab16a0b9d3bf1533ae5f53b179cc95730f522b1b8494fe9', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":7,"charStart":2700,"charEnd":2816,"clauseNoPath":"SYN-LXFD-04-005","fileId":null}]'::jsonb, 'CURRENT', 27, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-006 消防水泵与管网（消防与应急，正文 113 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-006', 'SYN-LXFD-04-006', '消防水泵与管网', '场站消防水泵、稳压装置和消防管网应保持完好，消防水泵应每月启动试验一次，管网阀门应处于正常启闭位置并标识清楚。寒冷季节应对消防管道和室外消火栓采取防冻措施。发现管网压力不足、阀门渗漏或水泵无法启动的，应立即组织维修并做好记录。', '5068834d7610c76a7760f8440c68bd72321089ea0bfbecd6c3cb124868b69bc7', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":7,"charStart":2800,"charEnd":2913,"clauseNoPath":"SYN-LXFD-04-006","fileId":null}]'::jsonb, 'CURRENT', 28, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-007 应急物资储备（消防与应急，正文 109 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-007', 'SYN-LXFD-04-007', '应急物资储备', '场站应按照风险评估结果配备应急照明、急救箱、担架、正压式空气呼吸器、防汛沙袋和堵漏工具等应急物资，并建立物资清单。应急物资应定点存放、专人管理、定期检查，对过期、失效或损坏的物资应及时补充和更换，严禁挪用应急救援物资。', '92916695aa4b190872560855f6a698aa456346bc2f681353172e4a5790a7e829', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":8,"charStart":2900,"charEnd":3009,"clauseNoPath":"SYN-LXFD-04-007","fileId":null}]'::jsonb, 'CURRENT', 29, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-04-008 火灾报警与处置（消防与应急，正文 122 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-04-008', 'SYN-LXFD-04-008', '火灾报警与处置', '升压站主控室、配电室、电缆夹层和风机机舱的火灾探测器应保持正常运行，报警信号应能及时传输至有人值守的控制室。值班人员接到火灾报警后，应立即核实报警位置，按照现场处置方案组织处置，并如实记录报警时间、原因和处置结果；确属误报的，应查明原因并修复。', '4a02f3f56857eddbe51df886b297bc5f85c975f949d3a8fc5d661d6567ab5709', 1,
     'MANDATORY', 'WIND_POWER', '["消防与应急"]'::jsonb, '[{"page":8,"charStart":3000,"charEnd":3122,"clauseNoPath":"SYN-LXFD-04-008","fileId":null}]'::jsonb, 'CURRENT', 30, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-001 高处作业许可（作业安全，正文 119 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-001', 'SYN-LXFD-05-001', '高处作业许可', '在风力发电机组塔筒、机舱、轮毂及升压站构架等高处部位作业前，应办理高处作业票，明确作业内容、作业时间、监护人和安全措施。作业票未经审批不得开工，作业过程中应全程有人监护，作业结束后应由监护人与作业负责人共同确认现场无遗留隐患并关闭作业票。', 'c3572232047573a234b25374f6c8ecf8321d92e60281048c53f06c2493806693', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":8,"charStart":3100,"charEnd":3219,"clauseNoPath":"SYN-LXFD-05-001","fileId":null}]'::jsonb, 'CURRENT', 31, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-002 临边防护（作业安全，正文 108 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-002', 'SYN-LXFD-05-002', '临边防护', '在塔筒平台、机舱吊装口、箱变顶部及升压站屋面等高处平台临边作业时，应设置符合要求的防护栏杆和挡脚板，平台孔洞应加盖板或设置围栏。防护设施缺失、损坏或未经验收的，作业人员应停止作业并报告，待整改验收合格后方可恢复作业。', '1e55592cbbfb39bb532af392c852d6d87c465d12ddeea6d3d2f8c0e35e575739', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":8,"charStart":3200,"charEnd":3308,"clauseNoPath":"SYN-LXFD-05-002","fileId":null}]'::jsonb, 'CURRENT', 32, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-003 有限空间作业（作业安全，正文 114 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-003', 'SYN-LXFD-05-003', '有限空间作业', '进入箱式变压器油坑、电缆沟、集水井和消防水池等有限空间作业前，应办理有限空间作业票，进行氧气、可燃气体和有毒气体检测，并采取通风、监护和个体防护措施。检测不合格的，不得进入作业；作业过程中应持续监测，发生异常时应立即撤离并报告。', 'a2b43b976f7c338e16d2b759e8737b524148c5ca658b6f88bbed990134c65b29', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":9,"charStart":3300,"charEnd":3414,"clauseNoPath":"SYN-LXFD-05-003","fileId":null}]'::jsonb, 'CURRENT', 33, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-004 电气作业安全（作业安全，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-004', 'SYN-LXFD-05-004', '电气作业安全', '电气设备检修应严格执行停电、验电、装设接地线、悬挂标示牌和装设遮栏等措施，工作负责人应向作业人员交代带电部位和安全距离。电气作业应两人及以上进行，严禁单独从事高压设备操作。工作结束后应清点工具、拆除接地线，确认无误后方可恢复送电。', '47d0e6f13665a6ce456100f23466fc2b94a0ad2836680f9678f679b661414d0f', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":9,"charStart":3400,"charEnd":3515,"clauseNoPath":"SYN-LXFD-05-004","fileId":null}]'::jsonb, 'CURRENT', 34, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-005 吊装作业（作业安全，正文 120 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-005', 'SYN-LXFD-05-005', '吊装作业', '风机部件、箱式变压器和备品备件的吊装作业应编制吊装方案，明确吊装工艺、吊具选型和警戒范围。作业前应检查钢丝绳、卸扣和吊钩的完好情况，核实吊物重量与绑扎方式。吊装过程中，吊物下方严禁站人，遇有大风、雷雨或能见度不足等恶劣天气时应停止吊装作业。', '0dfa8ecd23975f128ddd299fc4f236e63f20764a0c15aed6fc2e593ecc895612', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":9,"charStart":3500,"charEnd":3620,"clauseNoPath":"SYN-LXFD-05-005","fileId":null}]'::jsonb, 'CURRENT', 35, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-006 防坠落与安全带（作业安全，正文 102 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-006', 'SYN-LXFD-05-006', '防坠落与安全带', '高处作业人员应正确佩戴全身式安全带，并采用高挂低用方式将安全绳挂接在牢固可靠的构件上，移动过程中不得失去保护。攀爬塔筒时应使用防坠落装置，工具和材料应装入工具袋或绑扎牢固，严禁上下抛掷工具、材料和零部件。', 'bd705e0a78afba824de95d01238b538bf8da7cdea1c31ec13560a9c9a0b684f4', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":9,"charStart":3600,"charEnd":3702,"clauseNoPath":"SYN-LXFD-05-006","fileId":null}]'::jsonb, 'CURRENT', 36, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-007 车辆与场区交通（作业安全，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-007', 'SYN-LXFD-05-007', '车辆与场区交通', '进入场区的车辆应按照限速标志行驶，服从场站值班人员指挥，危险路段和转弯处应减速慢行并鸣笛示意。车辆应停放在指定区域，不得占用消防通道和风机吊装作业场地。运送大件设备的车辆应制定运输方案，必要时安排专人引导，确保道路和架空线路安全。', 'e7b4507df809086006b8f3c5af0c9d780a824763e28bdc9e68b5547ad3d80e7c', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":10,"charStart":3700,"charEnd":3815,"clauseNoPath":"SYN-LXFD-05-007","fileId":null}]'::jsonb, 'CURRENT', 37, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-05-008 作业票与工作监护（作业安全，正文 120 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-05-008', 'SYN-LXFD-05-008', '作业票与工作监护', '动火、高处、有限空间、吊装和电气等危险作业应实行作业票管理，作业票应载明作业内容、风险分析、安全措施和有效期限。作业负责人应在作业前核对安全措施落实情况，监护人应坚守岗位，不得擅自离岗或兼做其他工作；作业票过期或作业条件变化时，应重新办理。', '811b6d7b6accac5d009b02c3b31517b6b257b2807ea3652f34e1c08620c96348', 1,
     'MANDATORY', 'WIND_POWER', '["作业安全"]'::jsonb, '[{"page":10,"charStart":3800,"charEnd":3920,"clauseNoPath":"SYN-LXFD-05-008","fileId":null}]'::jsonb, 'CURRENT', 38, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-001 个体防护用品（职业健康，正文 107 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-001', 'SYN-LXFD-06-001', '个体防护用品', '作业人员应根据作业岗位和作业环境，配备并正确佩戴安全帽、安全带、绝缘鞋、防护手套及护目镜等个体防护用品。场站应建立个体防护用品发放台账，定期检查用品完好状态，对超过使用期限或存在破损的用品应及时更换，不得继续使用。', '4ff26d21677ff8a3fe1bca47b75b15d1059c4b14ac9f8e6be4167960895b19b4', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":10,"charStart":3900,"charEnd":4007,"clauseNoPath":"SYN-LXFD-06-001","fileId":null}]'::jsonb, 'CURRENT', 39, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-002 噪声与振动防护（职业健康，正文 120 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-002', 'SYN-LXFD-06-002', '噪声与振动防护', '进入风机机舱、齿轮箱附近和升压站主变区域等噪声较高的场所，作业人员应佩戴符合要求的护耳器，并控制连续作业时间。场站应定期委托有资质的机构对噪声和振动强度进行检测，检测结果超过限值时，应采取隔声降噪、缩短接触时间等措施，并将结果告知作业人员。', 'fef6192a08b7ff64de5e58d12d5c2b729a0899c8fdc05438e5de917bfb37d75c', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":10,"charStart":4000,"charEnd":4120,"clauseNoPath":"SYN-LXFD-06-002","fileId":null}]'::jsonb, 'CURRENT', 40, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-003 职业健康检查（职业健康，正文 116 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-003', 'SYN-LXFD-06-003', '职业健康检查', '场站应组织接触噪声、高温、粉尘和电工作业的员工进行上岗前、在岗期间和离岗时的职业健康检查，并建立职业健康监护档案。检查发现职业禁忌证或健康损害的，应及时调整工作岗位并安排复查，检查结果应当如实告知本人，档案应妥善保存并保护个人隐私。', 'db65aa093d9be49ceaeff2c94d584e143d4eeabc85f55041673eaf90c9f46220', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":11,"charStart":4100,"charEnd":4216,"clauseNoPath":"SYN-LXFD-06-003","fileId":null}]'::jsonb, 'CURRENT', 41, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-004 高温与低温作业（职业健康，正文 114 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-004', 'SYN-LXFD-06-004', '高温与低温作业', '夏季高温时段，场站应合理安排室外巡视和检修作业时间，避开高温峰值时段，并为作业人员提供清凉饮料和防暑降温药品。冬季低温和大风时段，应配备防寒保暖用品，作业人员出现手足麻木、反应迟钝等情况时，应立即停止作业并进入温暖区域休息恢复。', '55743925e3eb3278e4730c00448186f2e177dbafa17a0279f060aab7d5409839', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":11,"charStart":4200,"charEnd":4314,"clauseNoPath":"SYN-LXFD-06-004","fileId":null}]'::jsonb, 'CURRENT', 42, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-005 有毒有害物质（职业健康，正文 111 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-005', 'SYN-LXFD-06-005', '有毒有害物质', '场站使用的润滑油、液压油、蓄电池电解液和清洗剂等化学品，应分类存放于专用库房或柜内，容器应密封并张贴安全标签，现场应配备相应的防护用品和应急处置物资。废油和废电池应集中收集并交由有资质单位处置，严禁随意倾倒或混入生活垃圾。', '6d63ce302697880f2213f1e208f73b7bc7274880eeb0771ac5934b9b6baa3e7f', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":11,"charStart":4300,"charEnd":4411,"clauseNoPath":"SYN-LXFD-06-005","fileId":null}]'::jsonb, 'CURRENT', 43, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- SYN-LXFD-06-006 职业卫生培训与告知（职业健康，正文 115 字，MANDATORY）
INSERT INTO kb_clause
    (standard_version_id, document_id, clause_no, clause_path, title, text_content, text_hash, clause_level,
     mandatory, industry_code, domain_tags, anchors, status, sort_no, version, created_by, updated_by)
VALUES
    ((SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL),
     'SYN-LXFD-06-006', 'SYN-LXFD-06-006', '职业卫生培训与告知', '场站应在劳动合同或补充协议中如实告知员工工作过程中可能接触的职业病危害因素及防护措施，并在作业场所醒目位置设置职业危害告知牌。职业卫生培训应纳入年度培训计划，培训内容应包括危害识别、防护用品使用和应急处置方法，培训记录应留存备查。', '4b4f41f7a81bdc6f326883b89a58bfe9a7a311ddb9c1e064e84e3b9324f97741', 1,
     'MANDATORY', 'WIND_POWER', '["职业健康"]'::jsonb, '[{"page":11,"charStart":4400,"charEnd":4515,"clauseNoPath":"SYN-LXFD-06-006","fileId":null}]'::jsonb, 'CURRENT', 44, 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));

-- ---------- 5. 知识片段（44 个；每条条款整条 1 个 chunk，content = 条款正文） ----------
-- embedding_text = 标准编号 + 空格 + 条款号 + 空格 + 标题 + 空格 + [行业] + 空格 + 领域:标签 + 换行(chr(10)) + 正文
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '为规范陆上风电场安全评估工作，统一评估尺度与隐患判定口径，制定本演示标准。本标准适用于陆上风电场运行、检修及改造阶段的安全评估活动，覆盖安全管理、设备设施、消防与应急、作业安全和职业健康等方面，评估人员应依照本标准逐条核对并记录结果。本文件为合成演示数据，不代表任何真实标准。', 0, 138, 138, 'SYN-LXFD-01-001',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-001 目的与适用范围 [WIND_POWER] 领域:总则' || chr(10) || '为规范陆上风电场安全评估工作，统一评估尺度与隐患判定口径，制定本演示标准。本标准适用于陆上风电场运行、检修及改造阶段的安全评估活动，覆盖安全管理、设备设施、消防与应急、作业安全和职业健康等方面，评估人员应依照本标准逐条核对并记录结果。本文件为合成演示数据，不代表任何真实标准。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '安全评估应坚持实事求是、客观公正的原则，以现场查证、记录查阅和人员访谈获得的证据为依据。评估人员不得以主观推测代替客观证据，不得编造、篡改或漏记检查发现的问题，评估结论应明确对应条款与事实描述，做到可追溯、可复核。', 0, 107, 107, 'SYN-LXFD-01-002',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-002 评估原则 [WIND_POWER] 领域:总则' || chr(10) || '安全评估应坚持实事求是、客观公正的原则，以现场查证、记录查阅和人员访谈获得的证据为依据。评估人员不得以主观推测代替客观证据，不得编造、篡改或漏记检查发现的问题，评估结论应明确对应条款与事实描述，做到可追溯、可复核。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '本演示标准所称隐患，是指可能导致人员伤害、设备损坏或环境影响的设施缺陷、管理缺失和作业违章。所称重大问题，是指可能直接导致人身伤亡或大面积停机的事故隐患。评估过程中使用的术语，除本演示标准另有说明外，均应按照前款定义理解。', 0, 111, 111, 'SYN-LXFD-01-003',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-003 术语和定义 [WIND_POWER] 领域:总则' || chr(10) || '本演示标准所称隐患，是指可能导致人员伤害、设备损坏或环境影响的设施缺陷、管理缺失和作业违章。所称重大问题，是指可能直接导致人身伤亡或大面积停机的事故隐患。评估过程中使用的术语，除本演示标准另有说明外，均应按照前款定义理解。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '安全评估应按资料准备、现场检查、问题汇总、规则计分和报告编制五个阶段实施。评估前应成立评估组并明确分工，现场检查应覆盖全部评估范围和重点部位，问题汇总应与被评估单位交换意见，规则计分应由评估人员依据评分规则库确定，报告应如实反映评估过程与结论。', 0, 122, 122, 'SYN-LXFD-01-004',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-004 评估程序 [WIND_POWER] 领域:总则' || chr(10) || '安全评估应按资料准备、现场检查、问题汇总、规则计分和报告编制五个阶段实施。评估前应成立评估组并明确分工，现场检查应覆盖全部评估范围和重点部位，问题汇总应与被评估单位交换意见，规则计分应由评估人员依据评分规则库确定，报告应如实反映评估过程与结论。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '评估过程中形成的检查表、照片、影像、访谈记录和资料复制件等证据，应统一编号并注明来源、时间和提供人。证据材料应做到一问题一证据，确保问题描述与证据内容相互对应。未经被评估单位确认的口头说明，不得单独作为判定问题的依据。', 0, 109, 109, 'SYN-LXFD-01-005',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-005 证据与记录要求 [WIND_POWER] 领域:总则' || chr(10) || '评估过程中形成的检查表、照片、影像、访谈记录和资料复制件等证据，应统一编号并注明来源、时间和提供人。证据材料应做到一问题一证据，确保问题描述与证据内容相互对应。未经被评估单位确认的口头说明，不得单独作为判定问题的依据。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-01-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '评估得分应根据评分规则库逐条计算，固定分规则按数量累计并执行单条上限，区间分规则应由评估人员在区间内根据情节轻重合理取值并说明理由，阶梯分规则按出现次数分档计分。评估结果应形成问题清单和整改建议，并反馈被评估单位用于闭环整改。', 0, 113, 113, 'SYN-LXFD-01-006',
     'EFFECTIVE', 'WIND_POWER', '["总则"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-01-006 评分与结果应用 [WIND_POWER] 领域:总则' || chr(10) || '评估得分应根据评分规则库逐条计算，固定分规则按数量累计并执行单条上限，区间分规则应由评估人员在区间内根据情节轻重合理取值并说明理由，阶梯分规则按出现次数分档计分。评估结果应形成问题清单和整改建议，并反馈被评估单位用于闭环整改。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '新入场人员应完成场站级、部门级和班组级三级安全教育，经考核合格后方可上岗作业。场站应建立培训记录台账，如实记录培训时间、内容、讲师和考核结果，并保存培训签到与试卷资料。未完成三级安全教育的人员，不得安排进入生产现场作业。', 0, 110, 110, 'SYN-LXFD-02-001',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-001 安全培训记录 [WIND_POWER] 领域:安全管理' || chr(10) || '新入场人员应完成场站级、部门级和班组级三级安全教育，经考核合格后方可上岗作业。场站应建立培训记录台账，如实记录培训时间、内容、讲师和考核结果，并保存培训签到与试卷资料。未完成三级安全教育的人员，不得安排进入生产现场作业。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应建立覆盖场长、安全员、值班员和检修工等岗位的安全生产责任制，明确各岗位的安全职责、权限和考核标准。安全生产责任制应经场站负责人批准后发布，每年至少评审一次，岗位调整或设备改造后应及时修订，并组织相关人员学习签字确认。', 0, 111, 111, 'SYN-LXFD-02-002',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-002 安全生产责任制 [WIND_POWER] 领域:安全管理' || chr(10) || '场站应建立覆盖场长、安全员、值班员和检修工等岗位的安全生产责任制，明确各岗位的安全职责、权限和考核标准。安全生产责任制应经场站负责人批准后发布，每年至少评审一次，岗位调整或设备改造后应及时修订，并组织相关人员学习签字确认。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应保障安全生产费用足额提取和专款专用，优先用于消防器材更新、个体防护用品配备、安全标志设置、隐患治理和应急物资储备。安全生产费用应建立使用台账，如实记录支出项目、金额和用途，不得挪作与安全生产无关的支出。', 0, 104, 104, 'SYN-LXFD-02-003',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-003 安全生产投入 [WIND_POWER] 领域:安全管理' || chr(10) || '场站应保障安全生产费用足额提取和专款专用，优先用于消防器材更新、个体防护用品配备、安全标志设置、隐患治理和应急物资储备。安全生产费用应建立使用台账，如实记录支出项目、金额和用途，不得挪作与安全生产无关的支出。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '进入场站从事施工、检修、保洁和设备安装等作业的外来单位，应具备相应资质并与场站签订安全管理协议，明确双方安全责任。外来作业人员入场前应接受安全告知和风险交底，作业过程应由场站指定专人进行监督检查，发现违章作业应立即制止。', 0, 110, 110, 'SYN-LXFD-02-004',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-004 相关方管理 [WIND_POWER] 领域:安全管理' || chr(10) || '进入场站从事施工、检修、保洁和设备安装等作业的外来单位，应具备相应资质并与场站签订安全管理协议，明确双方安全责任。外来作业人员入场前应接受安全告知和风险交底，作业过程应由场站指定专人进行监督检查，发现违章作业应立即制止。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应建立隐患排查治理制度，定期组织综合检查、专项检查和日常巡查，对发现的隐患实行登记、评估、整改、验收和销号全过程管理。能够立即整改的隐患应立即消除，暂时不能整改的应制定整改方案并落实临时管控措施，重大隐患应向场站负责人报告。', 0, 114, 114, 'SYN-LXFD-02-005',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-005 隐患排查治理 [WIND_POWER] 领域:安全管理' || chr(10) || '场站应建立隐患排查治理制度，定期组织综合检查、专项检查和日常巡查，对发现的隐患实行登记、评估、整改、验收和销号全过程管理。能够立即整改的隐患应立即消除，暂时不能整改的应制定整改方案并落实临时管控措施，重大隐患应向场站负责人报告。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应定期召开安全生产例会，分析安全形势、通报隐患整改情况并部署下一阶段重点工作，会议应形成纪要并留存签到记录。每日班前会应对当班作业任务进行安全交底，说明作业风险、防控措施和应急处置要求，交底情况应记录并由参加人员签字。', 0, 111, 111, 'SYN-LXFD-02-006',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-006 安全会议与交底 [WIND_POWER] 领域:安全管理' || chr(10) || '场站应定期召开安全生产例会，分析安全形势、通报隐患整改情况并部署下一阶段重点工作，会议应形成纪要并留存签到记录。每日班前会应对当班作业任务进行安全交底，说明作业风险、防控措施和应急处置要求，交底情况应记录并由参加人员签字。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-007' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '设备改造、工艺调整、人员岗位变动或管理制度修订时，场站应开展变更风险评估，识别变更可能带来的新风险并制定控制措施。变更实施前应对相关人员进行培训和告知，变更完成后应组织验收，确认安全措施有效后方可投入正常运行，变更资料应归档保存。', 0, 115, 115, 'SYN-LXFD-02-007',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-007 变更管理 [WIND_POWER] 领域:安全管理' || chr(10) || '设备改造、工艺调整、人员岗位变动或管理制度修订时，场站应开展变更风险评估，识别变更可能带来的新风险并制定控制措施。变更实施前应对相关人员进行培训和告知，变更完成后应组织验收，确认安全措施有效后方可投入正常运行，变更资料应归档保存。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-02-008' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应将安全生产目标完成情况、隐患整改及时率和违章行为纳入岗位绩效考核，考核结果应与奖惩挂钩。对及时发现并报告重大隐患、有效避免事故的人员应给予奖励；对违章指挥、违章作业和违反劳动纪律的行为，应按照场站管理制度进行处理并记录在案。', 0, 115, 115, 'SYN-LXFD-02-008',
     'EFFECTIVE', 'WIND_POWER', '["安全管理"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-02-008 安全绩效考核 [WIND_POWER] 领域:安全管理' || chr(10) || '场站应将安全生产目标完成情况、隐患整改及时率和违章行为纳入岗位绩效考核，考核结果应与奖惩挂钩。对及时发现并报告重大隐患、有效避免事故的人员应给予奖励；对违章指挥、违章作业和违反劳动纪律的行为，应按照场站管理制度进行处理并记录在案。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '变配电设备、箱式变压器和风力发电机组应按规定的周期开展巡视检查，巡视应覆盖外观、温度、油位、声响和接地状态等项目。巡视人员应如实填写巡视记录，发现渗漏、异响、过热或绝缘异常等情况，应及时上报并跟踪处置，不得让设备带病运行。', 0, 111, 111, 'SYN-LXFD-03-001',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-001 设备定期巡视 [WIND_POWER] 领域:设备设施' || chr(10) || '变配电设备、箱式变压器和风力发电机组应按规定的周期开展巡视检查，巡视应覆盖外观、温度、油位、声响和接地状态等项目。巡视人员应如实填写巡视记录，发现渗漏、异响、过热或绝缘异常等情况，应及时上报并跟踪处置，不得让设备带病运行。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '风力发电机组应保持塔筒门、机舱盖板、轮毂导流罩和各处检修孔口的锁闭与密封完好，塔筒爬梯、助爬器和防坠落装置应齐全有效。机组急停按钮、偏航与变桨系统的安全保护功能应定期试验，试验发现保护失效的，应立即停机并查明原因，故障排除后方可恢复运行。', 0, 119, 119, 'SYN-LXFD-03-002',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-002 风力发电机组防护 [WIND_POWER] 领域:设备设施' || chr(10) || '风力发电机组应保持塔筒门、机舱盖板、轮毂导流罩和各处检修孔口的锁闭与密封完好，塔筒爬梯、助爬器和防坠落装置应齐全有效。机组急停按钮、偏航与变桨系统的安全保护功能应定期试验，试验发现保护失效的，应立即停机并查明原因，故障排除后方可恢复运行。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '箱式变压器应安装在基础稳固、排水通畅的位置，围栏、警示标识和锁具应保持完好，周围不得堆放易燃物品和杂物。运维人员应定期检查油温、油位、呼吸器和接地装置，发现渗漏油、异响或温升异常时，应及时按照规定程序停运检查并做好记录。', 0, 110, 110, 'SYN-LXFD-03-003',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-003 箱式变压器管理 [WIND_POWER] 领域:设备设施' || chr(10) || '箱式变压器应安装在基础稳固、排水通畅的位置，围栏、警示标识和锁具应保持完好，周围不得堆放易燃物品和杂物。运维人员应定期检查油温、油位、呼吸器和接地装置，发现渗漏油、异响或温升异常时，应及时按照规定程序停运检查并做好记录。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '升压站配电室内的开关柜、母线和电缆应保持清洁干燥，柜内加热除湿装置应运行正常，防小动物挡板和孔洞封堵应完整。配电室应配置绝缘垫、绝缘手套和验电器等安全工器具，并定期送检。严禁在带电设备附近存放杂物或使用未经检验的工器具。', 0, 110, 110, 'SYN-LXFD-03-004',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-004 升压站配电装置 [WIND_POWER] 领域:设备设施' || chr(10) || '升压站配电室内的开关柜、母线和电缆应保持清洁干燥，柜内加热除湿装置应运行正常，防小动物挡板和孔洞封堵应完整。配电室应配置绝缘垫、绝缘手套和验电器等安全工器具，并定期送检。严禁在带电设备附近存放杂物或使用未经检验的工器具。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '风力发电机组、箱式变压器、升压站构架和电缆金属护层应可靠接地，接地电阻应满足设计要求并定期检测。场站应在雷雨季节前完成防雷装置检查，对接闪器、引下线和浪涌保护器发现锈蚀、断股或失效的，应及时修复或更换，检测和维修记录应存档备查。', 0, 114, 114, 'SYN-LXFD-03-005',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-005 接地与防雷 [WIND_POWER] 领域:设备设施' || chr(10) || '风力发电机组、箱式变压器、升压站构架和电缆金属护层应可靠接地，接地电阻应满足设计要求并定期检测。场站应在雷雨季节前完成防雷装置检查，对接闪器、引下线和浪涌保护器发现锈蚀、断股或失效的，应及时修复或更换，检测和维修记录应存档备查。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应在升压站入口、配电室、油品存放间和风机塔筒入口等部位设置明显的安全警示标志，标明禁止、警告、指令和提示信息。设备检修期间应设置警戒区域和围栏，并悬挂标示牌，未经作业负责人许可，无关人员不得进入警戒区域或擅自移动安全标志。', 0, 113, 113, 'SYN-LXFD-03-006',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-006 安全标志与警戒 [WIND_POWER] 领域:设备设施' || chr(10) || '场站应在升压站入口、配电室、油品存放间和风机塔筒入口等部位设置明显的安全警示标志，标明禁止、警告、指令和提示信息。设备检修期间应设置警戒区域和围栏，并悬挂标示牌，未经作业负责人许可，无关人员不得进入警戒区域或擅自移动安全标志。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-007' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '起重机、高空作业车、升降平台等特种设备应定期检验并在有效期内使用，操作人员应持证上岗。绝缘工器具、安全带、安全绳和脚扣等安全工器具应按照周期送检或试验，建立台账并记录检验结果。超期未检、试验不合格或外观损坏的工器具，严禁发放使用。', 0, 115, 115, 'SYN-LXFD-03-007',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-007 特种设备与工器具 [WIND_POWER] 领域:设备设施' || chr(10) || '起重机、高空作业车、升降平台等特种设备应定期检验并在有效期内使用，操作人员应持证上岗。绝缘工器具、安全带、安全绳和脚扣等安全工器具应按照周期送检或试验，建立台账并记录检验结果。超期未检、试验不合格或外观损坏的工器具，严禁发放使用。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-03-008' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站宜在风力发电机组、箱式变压器和配电柜的显著位置设置设备标识牌，标明设备名称、编号与责任人。标识牌宜保持字迹清晰、固定牢固，出现褪色、破损或信息变更时宜及时更换，设备编号宜与运行台账和生产管理系统中的数据保持一致。', 0, 108, 108, 'SYN-LXFD-03-008',
     'EFFECTIVE', 'WIND_POWER', '["设备设施"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-03-008 设备标识管理 [WIND_POWER] 领域:设备设施' || chr(10) || '场站宜在风力发电机组、箱式变压器和配电柜的显著位置设置设备标识牌，标明设备名称、编号与责任人。标识牌宜保持字迹清晰、固定牢固，出现褪色、破损或信息变更时宜及时更换，设备编号宜与运行台账和生产管理系统中的数据保持一致。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。场站应明确灭火器的检查周期，每次检查应核对压力指示与外观状态，发现压力异常、软管老化或超过检定有效期的，应记录并立即更换处置。', 0, 104, 104, 'SYN-LXFD-04-001',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-001 风机机舱灭火器配置与检查 [WIND_POWER] 领域:消防与应急' || chr(10) || '每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，并固定在便于取用的位置。场站应明确灭火器的检查周期，每次检查应核对压力指示与外观状态，发现压力异常、软管老化或超过检定有效期的，应记录并立即更换处置。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应将消防设施纳入年度检查计划，检查范围应覆盖灭火器、消防栓、火灾报警装置、应急照明及疏散指示等设施，并留存检查记录与问题整改记录。检查发现设施缺失、损坏或功能失效的，应立即组织维修或补充配置，整改完成前应落实临时防控措施。', 0, 113, 113, 'SYN-LXFD-04-002',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-002 消防设施年度检查 [WIND_POWER] 领域:消防与应急' || chr(10) || '场站应将消防设施纳入年度检查计划，检查范围应覆盖灭火器、消防栓、火灾报警装置、应急照明及疏散指示等设施，并留存检查记录与问题整改记录。检查发现设施缺失、损坏或功能失效的，应立即组织维修或补充配置，整改完成前应落实临时防控措施。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应按照年度应急演练计划，定期组织火灾、触电、高处坠落和风机故障等场景的应急演练，并做好演练记录与影像资料留存。每次演练结束后，应对照预案评估响应速度、处置措施和物资保障情况，形成评估报告，对暴露出的问题应明确整改责任人和完成时限。', 0, 117, 117, 'SYN-LXFD-04-003',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-003 应急演练 [WIND_POWER] 领域:消防与应急' || chr(10) || '场站应按照年度应急演练计划，定期组织火灾、触电、高处坠落和风机故障等场景的应急演练，并做好演练记录与影像资料留存。每次演练结束后，应对照预案评估响应速度、处置措施和物资保障情况，形成评估报告，对暴露出的问题应明确整改责任人和完成时限。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '升压站、配电室、控制室和库房等场所应保持消防通道和安全出口畅通，通道内不得堆放设备、材料和杂物，安全出口不得上锁或封堵。疏散指示标志和应急照明应保持完好，每月至少试验一次，发现灯具不亮或指示方向错误的，应及时修复或更换。', 0, 110, 110, 'SYN-LXFD-04-004',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-004 消防通道与疏散 [WIND_POWER] 领域:消防与应急' || chr(10) || '升压站、配电室、控制室和库房等场所应保持消防通道和安全出口畅通，通道内不得堆放设备、材料和杂物，安全出口不得上锁或封堵。疏散指示标志和应急照明应保持完好，每月至少试验一次，发现灯具不亮或指示方向错误的，应及时修复或更换。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '在升压站、配电室、油品存放间、风机机舱及塔筒内进行电焊、气割等动火作业前，应办理动火作业票，清除作业区域及周边的可燃物，并配备足够数量的灭火器材。动火作业应设专人监护，作业结束后应检查现场确认无残留火种，监护人在确认安全后方可离开。', 0, 116, 116, 'SYN-LXFD-04-005',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-005 动火作业管理 [WIND_POWER] 领域:消防与应急' || chr(10) || '在升压站、配电室、油品存放间、风机机舱及塔筒内进行电焊、气割等动火作业前，应办理动火作业票，清除作业区域及周边的可燃物，并配备足够数量的灭火器材。动火作业应设专人监护，作业结束后应检查现场确认无残留火种，监护人在确认安全后方可离开。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站消防水泵、稳压装置和消防管网应保持完好，消防水泵应每月启动试验一次，管网阀门应处于正常启闭位置并标识清楚。寒冷季节应对消防管道和室外消火栓采取防冻措施。发现管网压力不足、阀门渗漏或水泵无法启动的，应立即组织维修并做好记录。', 0, 113, 113, 'SYN-LXFD-04-006',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-006 消防水泵与管网 [WIND_POWER] 领域:消防与应急' || chr(10) || '场站消防水泵、稳压装置和消防管网应保持完好，消防水泵应每月启动试验一次，管网阀门应处于正常启闭位置并标识清楚。寒冷季节应对消防管道和室外消火栓采取防冻措施。发现管网压力不足、阀门渗漏或水泵无法启动的，应立即组织维修并做好记录。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-007' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应按照风险评估结果配备应急照明、急救箱、担架、正压式空气呼吸器、防汛沙袋和堵漏工具等应急物资，并建立物资清单。应急物资应定点存放、专人管理、定期检查，对过期、失效或损坏的物资应及时补充和更换，严禁挪用应急救援物资。', 0, 109, 109, 'SYN-LXFD-04-007',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-007 应急物资储备 [WIND_POWER] 领域:消防与应急' || chr(10) || '场站应按照风险评估结果配备应急照明、急救箱、担架、正压式空气呼吸器、防汛沙袋和堵漏工具等应急物资，并建立物资清单。应急物资应定点存放、专人管理、定期检查，对过期、失效或损坏的物资应及时补充和更换，严禁挪用应急救援物资。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-04-008' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '升压站主控室、配电室、电缆夹层和风机机舱的火灾探测器应保持正常运行，报警信号应能及时传输至有人值守的控制室。值班人员接到火灾报警后，应立即核实报警位置，按照现场处置方案组织处置，并如实记录报警时间、原因和处置结果；确属误报的，应查明原因并修复。', 0, 122, 122, 'SYN-LXFD-04-008',
     'EFFECTIVE', 'WIND_POWER', '["消防与应急"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-04-008 火灾报警与处置 [WIND_POWER] 领域:消防与应急' || chr(10) || '升压站主控室、配电室、电缆夹层和风机机舱的火灾探测器应保持正常运行，报警信号应能及时传输至有人值守的控制室。值班人员接到火灾报警后，应立即核实报警位置，按照现场处置方案组织处置，并如实记录报警时间、原因和处置结果；确属误报的，应查明原因并修复。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '在风力发电机组塔筒、机舱、轮毂及升压站构架等高处部位作业前，应办理高处作业票，明确作业内容、作业时间、监护人和安全措施。作业票未经审批不得开工，作业过程中应全程有人监护，作业结束后应由监护人与作业负责人共同确认现场无遗留隐患并关闭作业票。', 0, 119, 119, 'SYN-LXFD-05-001',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-001 高处作业许可 [WIND_POWER] 领域:作业安全' || chr(10) || '在风力发电机组塔筒、机舱、轮毂及升压站构架等高处部位作业前，应办理高处作业票，明确作业内容、作业时间、监护人和安全措施。作业票未经审批不得开工，作业过程中应全程有人监护，作业结束后应由监护人与作业负责人共同确认现场无遗留隐患并关闭作业票。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '在塔筒平台、机舱吊装口、箱变顶部及升压站屋面等高处平台临边作业时，应设置符合要求的防护栏杆和挡脚板，平台孔洞应加盖板或设置围栏。防护设施缺失、损坏或未经验收的，作业人员应停止作业并报告，待整改验收合格后方可恢复作业。', 0, 108, 108, 'SYN-LXFD-05-002',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-002 临边防护 [WIND_POWER] 领域:作业安全' || chr(10) || '在塔筒平台、机舱吊装口、箱变顶部及升压站屋面等高处平台临边作业时，应设置符合要求的防护栏杆和挡脚板，平台孔洞应加盖板或设置围栏。防护设施缺失、损坏或未经验收的，作业人员应停止作业并报告，待整改验收合格后方可恢复作业。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '进入箱式变压器油坑、电缆沟、集水井和消防水池等有限空间作业前，应办理有限空间作业票，进行氧气、可燃气体和有毒气体检测，并采取通风、监护和个体防护措施。检测不合格的，不得进入作业；作业过程中应持续监测，发生异常时应立即撤离并报告。', 0, 114, 114, 'SYN-LXFD-05-003',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-003 有限空间作业 [WIND_POWER] 领域:作业安全' || chr(10) || '进入箱式变压器油坑、电缆沟、集水井和消防水池等有限空间作业前，应办理有限空间作业票，进行氧气、可燃气体和有毒气体检测，并采取通风、监护和个体防护措施。检测不合格的，不得进入作业；作业过程中应持续监测，发生异常时应立即撤离并报告。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '电气设备检修应严格执行停电、验电、装设接地线、悬挂标示牌和装设遮栏等措施，工作负责人应向作业人员交代带电部位和安全距离。电气作业应两人及以上进行，严禁单独从事高压设备操作。工作结束后应清点工具、拆除接地线，确认无误后方可恢复送电。', 0, 115, 115, 'SYN-LXFD-05-004',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-004 电气作业安全 [WIND_POWER] 领域:作业安全' || chr(10) || '电气设备检修应严格执行停电、验电、装设接地线、悬挂标示牌和装设遮栏等措施，工作负责人应向作业人员交代带电部位和安全距离。电气作业应两人及以上进行，严禁单独从事高压设备操作。工作结束后应清点工具、拆除接地线，确认无误后方可恢复送电。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '风机部件、箱式变压器和备品备件的吊装作业应编制吊装方案，明确吊装工艺、吊具选型和警戒范围。作业前应检查钢丝绳、卸扣和吊钩的完好情况，核实吊物重量与绑扎方式。吊装过程中，吊物下方严禁站人，遇有大风、雷雨或能见度不足等恶劣天气时应停止吊装作业。', 0, 120, 120, 'SYN-LXFD-05-005',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-005 吊装作业 [WIND_POWER] 领域:作业安全' || chr(10) || '风机部件、箱式变压器和备品备件的吊装作业应编制吊装方案，明确吊装工艺、吊具选型和警戒范围。作业前应检查钢丝绳、卸扣和吊钩的完好情况，核实吊物重量与绑扎方式。吊装过程中，吊物下方严禁站人，遇有大风、雷雨或能见度不足等恶劣天气时应停止吊装作业。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '高处作业人员应正确佩戴全身式安全带，并采用高挂低用方式将安全绳挂接在牢固可靠的构件上，移动过程中不得失去保护。攀爬塔筒时应使用防坠落装置，工具和材料应装入工具袋或绑扎牢固，严禁上下抛掷工具、材料和零部件。', 0, 102, 102, 'SYN-LXFD-05-006',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-006 防坠落与安全带 [WIND_POWER] 领域:作业安全' || chr(10) || '高处作业人员应正确佩戴全身式安全带，并采用高挂低用方式将安全绳挂接在牢固可靠的构件上，移动过程中不得失去保护。攀爬塔筒时应使用防坠落装置，工具和材料应装入工具袋或绑扎牢固，严禁上下抛掷工具、材料和零部件。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-007' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '进入场区的车辆应按照限速标志行驶，服从场站值班人员指挥，危险路段和转弯处应减速慢行并鸣笛示意。车辆应停放在指定区域，不得占用消防通道和风机吊装作业场地。运送大件设备的车辆应制定运输方案，必要时安排专人引导，确保道路和架空线路安全。', 0, 115, 115, 'SYN-LXFD-05-007',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-007 车辆与场区交通 [WIND_POWER] 领域:作业安全' || chr(10) || '进入场区的车辆应按照限速标志行驶，服从场站值班人员指挥，危险路段和转弯处应减速慢行并鸣笛示意。车辆应停放在指定区域，不得占用消防通道和风机吊装作业场地。运送大件设备的车辆应制定运输方案，必要时安排专人引导，确保道路和架空线路安全。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-05-008' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '动火、高处、有限空间、吊装和电气等危险作业应实行作业票管理，作业票应载明作业内容、风险分析、安全措施和有效期限。作业负责人应在作业前核对安全措施落实情况，监护人应坚守岗位，不得擅自离岗或兼做其他工作；作业票过期或作业条件变化时，应重新办理。', 0, 120, 120, 'SYN-LXFD-05-008',
     'EFFECTIVE', 'WIND_POWER', '["作业安全"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-05-008 作业票与工作监护 [WIND_POWER] 领域:作业安全' || chr(10) || '动火、高处、有限空间、吊装和电气等危险作业应实行作业票管理，作业票应载明作业内容、风险分析、安全措施和有效期限。作业负责人应在作业前核对安全措施落实情况，监护人应坚守岗位，不得擅自离岗或兼做其他工作；作业票过期或作业条件变化时，应重新办理。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-001' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '作业人员应根据作业岗位和作业环境，配备并正确佩戴安全帽、安全带、绝缘鞋、防护手套及护目镜等个体防护用品。场站应建立个体防护用品发放台账，定期检查用品完好状态，对超过使用期限或存在破损的用品应及时更换，不得继续使用。', 0, 107, 107, 'SYN-LXFD-06-001',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-001 个体防护用品 [WIND_POWER] 领域:职业健康' || chr(10) || '作业人员应根据作业岗位和作业环境，配备并正确佩戴安全帽、安全带、绝缘鞋、防护手套及护目镜等个体防护用品。场站应建立个体防护用品发放台账，定期检查用品完好状态，对超过使用期限或存在破损的用品应及时更换，不得继续使用。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-002' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '进入风机机舱、齿轮箱附近和升压站主变区域等噪声较高的场所，作业人员应佩戴符合要求的护耳器，并控制连续作业时间。场站应定期委托有资质的机构对噪声和振动强度进行检测，检测结果超过限值时，应采取隔声降噪、缩短接触时间等措施，并将结果告知作业人员。', 0, 120, 120, 'SYN-LXFD-06-002',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-002 噪声与振动防护 [WIND_POWER] 领域:职业健康' || chr(10) || '进入风机机舱、齿轮箱附近和升压站主变区域等噪声较高的场所，作业人员应佩戴符合要求的护耳器，并控制连续作业时间。场站应定期委托有资质的机构对噪声和振动强度进行检测，检测结果超过限值时，应采取隔声降噪、缩短接触时间等措施，并将结果告知作业人员。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-003' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应组织接触噪声、高温、粉尘和电工作业的员工进行上岗前、在岗期间和离岗时的职业健康检查，并建立职业健康监护档案。检查发现职业禁忌证或健康损害的，应及时调整工作岗位并安排复查，检查结果应当如实告知本人，档案应妥善保存并保护个人隐私。', 0, 116, 116, 'SYN-LXFD-06-003',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-003 职业健康检查 [WIND_POWER] 领域:职业健康' || chr(10) || '场站应组织接触噪声、高温、粉尘和电工作业的员工进行上岗前、在岗期间和离岗时的职业健康检查，并建立职业健康监护档案。检查发现职业禁忌证或健康损害的，应及时调整工作岗位并安排复查，检查结果应当如实告知本人，档案应妥善保存并保护个人隐私。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-004' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '夏季高温时段，场站应合理安排室外巡视和检修作业时间，避开高温峰值时段，并为作业人员提供清凉饮料和防暑降温药品。冬季低温和大风时段，应配备防寒保暖用品，作业人员出现手足麻木、反应迟钝等情况时，应立即停止作业并进入温暖区域休息恢复。', 0, 114, 114, 'SYN-LXFD-06-004',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-004 高温与低温作业 [WIND_POWER] 领域:职业健康' || chr(10) || '夏季高温时段，场站应合理安排室外巡视和检修作业时间，避开高温峰值时段，并为作业人员提供清凉饮料和防暑降温药品。冬季低温和大风时段，应配备防寒保暖用品，作业人员出现手足麻木、反应迟钝等情况时，应立即停止作业并进入温暖区域休息恢复。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-005' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站使用的润滑油、液压油、蓄电池电解液和清洗剂等化学品，应分类存放于专用库房或柜内，容器应密封并张贴安全标签，现场应配备相应的防护用品和应急处置物资。废油和废电池应集中收集并交由有资质单位处置，严禁随意倾倒或混入生活垃圾。', 0, 111, 111, 'SYN-LXFD-06-005',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-005 有毒有害物质 [WIND_POWER] 领域:职业健康' || chr(10) || '场站使用的润滑油、液压油、蓄电池电解液和清洗剂等化学品，应分类存放于专用库房或柜内，容器应密封并张贴安全标签，现场应配备相应的防护用品和应急处置物资。废油和废电池应集中收集并交由有资质单位处置，严禁随意倾倒或混入生活垃圾。');
INSERT INTO kb_chunk
    (clause_id, standard_version_id, chunk_no, content, char_start, char_end, token_count, clause_no,
     effect_status, industry_code, domain_tags, embedding_text)
VALUES
    ((SELECT id FROM kb_clause WHERE clause_no = 'SYN-LXFD-06-006' AND document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND deleted_at IS NULL LIMIT 1),
     (SELECT id FROM standard_version WHERE document_id = (SELECT id FROM standard_document WHERE standard_no = 'SYN-LXFD-2026' AND deleted_at IS NULL) AND is_current AND deleted_at IS NULL LIMIT 1),
     1, '场站应在劳动合同或补充协议中如实告知员工工作过程中可能接触的职业病危害因素及防护措施，并在作业场所醒目位置设置职业危害告知牌。职业卫生培训应纳入年度培训计划，培训内容应包括危害识别、防护用品使用和应急处置方法，培训记录应留存备查。', 0, 115, 115, 'SYN-LXFD-06-006',
     'EFFECTIVE', 'WIND_POWER', '["职业健康"]'::jsonb,
     'SYN-LXFD-2026 SYN-LXFD-06-006 职业卫生培训与告知 [WIND_POWER] 领域:职业健康' || chr(10) || '场站应在劳动合同或补充协议中如实告知员工工作过程中可能接触的职业病危害因素及防护措施，并在作业场所醒目位置设置职业危害告知牌。职业卫生培训应纳入年度培训计划，培训内容应包括危害识别、防护用品使用和应急处置方法，培训记录应留存备查。');

-- ---------- 6. 评分规则（3 条，均已发布且为当前版本；自拟合成，非真实扣分标准） ----------
-- R-FIRE-001（FIXED，GENERAL，关联条款 SYN-LXFD-04-001）
INSERT INTO scoring_rule
    (rule_code, rule_version, title, rule_text, level, issue_type, standard_version_id, clause_id,
     scoring_unit, calc_mode, unit_points, range_min, range_max, step_tiers, max_points, stackable,
     state, is_current, source_note, reviewed_by, reviewed_at, published_by, published_at, snapshot,
     created_by, updated_by)
VALUES
    ('R-FIRE-001', 1, '灭火器未按要求检查或失效（合成演示规则）', '每发现 1 具未按规定检查或已失效的灭火器计 1 分，单条问题上限 2 分（合成演示规则，非真实扣分标准）。', 'GENERAL', 'FIRE_EQUIPMENT', (SELECT c.standard_version_id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-04-001' AND c.deleted_at IS NULL LIMIT 1), (SELECT c.id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-04-001' AND c.deleted_at IS NULL LIMIT 1),
     'PER_ITEM', 'FIXED', 1.00, NULL, NULL, NULL, 2.00, false,
     'PUBLISHED', true, '合成演示规则，自拟，非真实扣分标准', (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), '{"ruleCode":"R-FIRE-001","ruleVersion":1,"title":"灭火器未按要求检查或失效（合成演示规则）","ruleText":"每发现 1 具未按规定检查或已失效的灭火器计 1 分，单条问题上限 2 分（合成演示规则，非真实扣分标准）。","level":"GENERAL","issueType":"FIRE_EQUIPMENT","clauseNo":"SYN-LXFD-04-001","scoringUnit":"PER_ITEM","calcMode":"FIXED","unitPoints":1,"rangeMin":null,"rangeMax":null,"stepTiers":null,"maxPoints":2,"stackable":false,"sourceNote":"合成演示规则，自拟，非真实扣分标准"}'::jsonb,
     (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- R-FIRE-002（RANGE，SERIOUS，关联条款 SYN-LXFD-04-002）
INSERT INTO scoring_rule
    (rule_code, rule_version, title, rule_text, level, issue_type, standard_version_id, clause_id,
     scoring_unit, calc_mode, unit_points, range_min, range_max, step_tiers, max_points, stackable,
     state, is_current, source_note, reviewed_by, reviewed_at, published_by, published_at, snapshot,
     created_by, updated_by)
VALUES
    ('R-FIRE-002', 1, '消防设施配置不足（合成演示规则）', '按缺失数量每具计 1–2 分，单条上限 2 分（合成演示规则）。', 'SERIOUS', 'FIRE_EQUIPMENT', (SELECT c.standard_version_id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-04-002' AND c.deleted_at IS NULL LIMIT 1), (SELECT c.id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-04-002' AND c.deleted_at IS NULL LIMIT 1),
     'PER_ITEM', 'RANGE', NULL, 1.00, 2.00, NULL, 2.00, false,
     'PUBLISHED', true, '合成演示规则，自拟，非真实扣分标准', (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), '{"ruleCode":"R-FIRE-002","ruleVersion":1,"title":"消防设施配置不足（合成演示规则）","ruleText":"按缺失数量每具计 1–2 分，单条上限 2 分（合成演示规则）。","level":"SERIOUS","issueType":"FIRE_EQUIPMENT","clauseNo":"SYN-LXFD-04-002","scoringUnit":"PER_ITEM","calcMode":"RANGE","unitPoints":null,"rangeMin":1,"rangeMax":2,"stepTiers":null,"maxPoints":2,"stackable":false,"sourceNote":"合成演示规则，自拟，非真实扣分标准"}'::jsonb,
     (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
-- R-STEP-001（STEP，SERIOUS，关联条款 SYN-LXFD-05-001）
INSERT INTO scoring_rule
    (rule_code, rule_version, title, rule_text, level, issue_type, standard_version_id, clause_id,
     scoring_unit, calc_mode, unit_points, range_min, range_max, step_tiers, max_points, stackable,
     state, is_current, source_note, reviewed_by, reviewed_at, published_by, published_at, snapshot,
     created_by, updated_by)
VALUES
    ('R-STEP-001', 1, '同一问题重复出现（合成演示规则）', '同一问题在评估期内第 1–2 次出现每次计 2 分，第 3 次及以上每次计 4 分，单条上限 4 分（合成演示规则）。', 'SERIOUS', 'REPEAT_ISSUE', (SELECT c.standard_version_id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-05-001' AND c.deleted_at IS NULL LIMIT 1), (SELECT c.id FROM kb_clause c JOIN standard_version v ON v.id = c.standard_version_id JOIN standard_document d ON d.id = v.document_id WHERE d.standard_no = 'SYN-LXFD-2026' AND c.clause_no = 'SYN-LXFD-05-001' AND c.deleted_at IS NULL LIMIT 1),
     'PER_TIME', 'STEP', NULL, NULL, NULL, '[{"from":1,"to":2,"points":2},{"from":3,"to":null,"points":4}]'::jsonb, 4.00, false,
     'PUBLISHED', true, '合成演示规则，自拟，非真实扣分标准', (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), now(), '{"ruleCode":"R-STEP-001","ruleVersion":1,"title":"同一问题重复出现（合成演示规则）","ruleText":"同一问题在评估期内第 1–2 次出现每次计 2 分，第 3 次及以上每次计 4 分，单条上限 4 分（合成演示规则）。","level":"SERIOUS","issueType":"REPEAT_ISSUE","clauseNo":"SYN-LXFD-05-001","scoringUnit":"PER_TIME","calcMode":"STEP","unitPoints":null,"rangeMin":null,"rangeMax":null,"stepTiers":[{"from":1,"to":2,"points":2},{"from":3,"to":null,"points":4}],"maxPoints":4,"stackable":false,"sourceNote":"合成演示规则，自拟，非真实扣分标准"}'::jsonb,
     (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));

-- ---------- 7. 企业档案（合成） ----------
INSERT INTO enterprise_profile
    (company_name, industry, business_types, scale_note, posts, equipments, system_elements, remark, created_by, updated_by)
VALUES
    ('示范陆上风电场（合成）', '陆上风电', '["风力发电", "新能源"]'::jsonb, '装机 50 MW（合成数据）',
     '["场长", "安全员", "值班员", "检修工"]'::jsonb, '["风力发电机组", "箱式变压器", "灭火器", "应急照明"]'::jsonb,
     '["安全生产责任制", "消防安全管理制度", "隐患排查治理制度", "应急管理制度"]'::jsonb,
     '合成演示企业档案，非真实企业数据', (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));

-- ---------- 8. 评估项目（合成；挂在刚插入的演示档案上） ----------
INSERT INTO project
    (name, code, industry, scope_note, start_date, end_date, enterprise_profile_id, enterprise_profile_version, created_by, updated_by)
VALUES
    ('示范陆上风电场 2026 年度安全评估（合成）', 'SYN-WIND-001', '陆上风电', '全场站（合成演示项目）',
     DATE '2026-01-01', DATE '2026-12-31',
     (SELECT id FROM enterprise_profile WHERE company_name = '示范陆上风电场（合成）' AND deleted_at IS NULL ORDER BY id DESC LIMIT 1), 0, (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1), (SELECT id FROM app_user WHERE role = 'ADMIN' AND deleted_at IS NULL ORDER BY id LIMIT 1));
