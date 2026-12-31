package com.sae;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模块边界（ArchUnit，CI 强制）。规划要求 6 条硬规则 + 白名单；M1 已有 auth/project/audit 三个业务模块，规则落到可执行代码：
 *
 * <ul>
 *   <li>R1 控制器只在 api 包；</li>
 *   <li>R2 跨模块只能依赖对方 api 包（白名单见下面三条依赖规则；新增依赖必须先改这里并走评审）；</li>
 *   <li>R3 common 不依赖任何业务模块；api 不直接依赖 infra；</li>
 *   <li>R4 domain 纯净：只依赖 JDK 与 domain 类型（无 Spring/JDBC/Web/JSON）；</li>
 *   <li>R5 @Transactional 只能出现在 app 层；</li>
 *   <li>R6 外部调用只在 infra（ai.infra / file.infra 等）——随对应模块在 M2/M3 出现时补规则。</li>
 * </ul>
 */
@AnalyzeClasses(packages = "com.sae", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** 所有模块都可依赖的框架/第三方包（业务模块之间的依赖不在此列，由下面三条规则单独约束）。 */
    private static final String[] FRAMEWORK_PACKAGES = {
            "java..", "javax..", "jakarta..", "org.springframework..", "org.slf4j..",
            "io.swagger..", "tools.jackson..", "com.fasterxml..", "com.github.benmanes..",
            "org.apache.pdfbox..", "org.apache.poi..", "com.sae"
    };

    private static String[] allowedFor(String module, String... whitelistedApis) {
        String[] result = new String[whitelistedApis.length + 2 + FRAMEWORK_PACKAGES.length];
        int i = 0;
        result[i++] = "com.sae." + module + "..";
        result[i++] = "com.sae.common..";
        for (String api : whitelistedApis) {
            result[i++] = api;
        }
        System.arraycopy(FRAMEWORK_PACKAGES, 0, result, i, FRAMEWORK_PACKAGES.length);
        return result;
    }

    @ArchTest
    static final ArchRule controllersLiveInApiPackages = classes()
            .that().areAnnotatedWith(RestController.class)
            .should().resideInAPackage("..api..");

    @ArchTest
    static final ArchRule domainIsFrameworkFree = classes()
            .that().resideInAPackage("..domain..")
            .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "com.sae..domain..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule transactionalOnlyInAppLayer = methods()
            .that().areAnnotatedWith(Transactional.class)
            .should().beDeclaredInClassesThat().resideInAPackage("..app..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule apiMustNotDependOnInfra = noClasses()
            .that().resideInAPackage("com.sae..api..")
            .should().dependOnClassesThat().resideInAPackage("com.sae..infra..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule commonMustNotDependOnBusinessModules = noClasses()
            .that().resideInAPackage("com.sae.common..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.sae.auth..", "com.sae.project..", "com.sae.audit..", "com.sae.file..",
                    "com.sae.kb..", "com.sae.rule..", "com.sae.batch..", "com.sae.demo..",
                    "com.sae.ai..", "com.sae.retrieval..", "com.sae.interpret..",
                    "com.sae.issue..", "com.sae.ledger..", "com.sae.remediation..",
                    "com.sae.agent..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule authModuleDependencies = classes()
            .that().resideInAPackage("com.sae.auth..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("auth", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule projectModuleDependencies = classes()
            .that().resideInAPackage("com.sae.project..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("project", "com.sae.auth.api..", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule auditModuleDependencies = classes()
            .that().resideInAPackage("com.sae.audit..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("audit"))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule fileModuleDependencies = classes()
            .that().resideInAPackage("com.sae.file..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("file", "com.sae.auth.api..", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule batchModuleDependencies = classes()
            .that().resideInAPackage("com.sae.batch..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("batch", "com.sae.auth.api..", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule kbModuleDependencies = classes()
            .that().resideInAPackage("com.sae.kb..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("kb", "com.sae.auth.api..", "com.sae.file.api..",
                    "com.sae.batch.api..", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule ruleModuleDependencies = classes()
            .that().resideInAPackage("com.sae.rule..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("rule", "com.sae.auth.api..", "com.sae.audit.api..",
                    "com.sae.file.api.."))
            .allowEmptyShould(true);

    /** 演示数据导入（db/demo 下的合成 SQL）：只做数据装载与审计，并在导入后提交 KB_INDEX 任务（batch.api）。 */
    @ArchTest
    static final ArchRule demoModuleDependencies = classes()
            .that().resideInAPackage("com.sae.demo..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("demo", "com.sae.auth.api..", "com.sae.audit.api..",
                    "com.sae.batch.api.."))
            .allowEmptyShould(true);

    /** ai 模块不依赖任何业务模块（只依赖 auth.api 取当前用户用于 AI 调用记录查询）；上下文由调用方组装传入。 */
    @ArchTest
    static final ArchRule aiModuleDependencies = classes()
            .that().resideInAPackage("com.sae.ai..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("ai", "com.sae.auth.api.."))
            .allowEmptyShould(true);

    /** retrieval：混合检索 + F1 编排；经 ai.api 调模型、经 kb/rule/project 的 api 只读取数、经 batch.api 提交索引任务。 */
    @ArchTest
    static final ArchRule retrievalModuleDependencies = classes()
            .that().resideInAPackage("com.sae.retrieval..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("retrieval", "com.sae.auth.api..", "com.sae.audit.api..",
                    "com.sae.ai.api..", "com.sae.kb.api..", "com.sae.rule.api..",
                    "com.sae.project.api..", "com.sae.batch.api.."))
            .allowEmptyShould(true);

    /** interpret：F2 条款解读与笔记；经 ai.api 调模型、经 kb/rule/project 的 api 只读取数、经 audit.api 留痕。 */
    @ArchTest
    static final ArchRule interpretModuleDependencies = classes()
            .that().resideInAPackage("com.sae.interpret..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("interpret", "com.sae.auth.api..", "com.sae.audit.api..",
                    "com.sae.ai.api..", "com.sae.kb.api..", "com.sae.rule.api..",
                    "com.sae.project.api.."))
            .allowEmptyShould(true);

    /**
     * issue（M5 问题单）：经 ai.api 抽取、经 rule.api 匹配与计分、经 kb.api 查条款、
     * 经 project.api 校验归属、经 file.api 存文件、经 audit.api 同事务审计、经 auth.api 取当前用户。
     */
    @ArchTest
    static final ArchRule issueModuleDependencies = classes()
            .that().resideInAPackage("com.sae.issue..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("issue", "com.sae.auth.api..", "com.sae.project.api..",
                    "com.sae.kb.api..", "com.sae.rule.api..", "com.sae.ai.api..",
                    "com.sae.audit.api..", "com.sae.file.api.."))
            .allowEmptyShould(true);

    /** ledger（M5 复核台账）：只读 issue.api 快照与 project.api，统计/导出不跨过台账读问题单明细。 */
    @ArchTest
    static final ArchRule ledgerModuleDependencies = classes()
            .that().resideInAPackage("com.sae.ledger..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("ledger", "com.sae.auth.api..", "com.sae.project.api..",
                    "com.sae.issue.api..", "com.sae.audit.api.."))
            .allowEmptyShould(true);

    /**
     * remediation（M5 整改方案 / M6 批量整改）：经 ai.api 生成、经 issue.api 读问题单、经 rule.api 读规则、
     * 经 project.api 校验归属；M6 批量整改经 file.api 读上传文件、实现 batch.api 的 JobHandler SPI 并经 JobService/JobItemService 提交与逐行记录。
     */
    @ArchTest
    static final ArchRule remediationModuleDependencies = classes()
            .that().resideInAPackage("com.sae.remediation..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("remediation", "com.sae.auth.api..", "com.sae.project.api..",
                    "com.sae.issue.api..", "com.sae.ai.api..", "com.sae.rule.api..",
                    "com.sae.audit.api..", "com.sae.file.api..", "com.sae.batch.api.."))
            .allowEmptyShould(true);

    /**
     * agent（M8 Agent 化）：ReAct 编排 + 工具注册/调用 + 会话记忆 + 运行状态。
     * 经 ai.api 调模型；经 retrieval.api/interpret.api/rule.api/ledger.api/project.api 的只读端口复用真实能力；
     * 经 auth.api 取当前用户、经 audit.api 留痕。
     */
    @ArchTest
    static final ArchRule agentModuleDependencies = classes()
            .that().resideInAPackage("com.sae.agent..")
            .should().onlyDependOnClassesThat()
            .resideInAnyPackage(allowedFor("agent", "com.sae.auth.api..", "com.sae.audit.api..",
                    "com.sae.ai.api..", "com.sae.retrieval.api..", "com.sae.interpret.api..",
                    "com.sae.rule.api..", "com.sae.project.api..", "com.sae.ledger.api.."))
            .allowEmptyShould(true);

    /** 保留：确保 domain 不依赖事务注解所在包之外的东西（上面 domainIsFrameworkFree 已覆盖）。 */
    @ArchTest
    static final ArchRule noPersistenceApiLeaksIntoDomain = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat(DescribedPredicate.describe("persistence/web types",
                    (JavaClass c) -> c.getPackageName().startsWith("org.springframework.jdbc")
                            || c.getPackageName().startsWith("jakarta.persistence")
                            || c.getPackageName().startsWith("org.springframework.web")))
            .allowEmptyShould(true);
}
