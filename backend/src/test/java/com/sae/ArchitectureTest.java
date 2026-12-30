package com.sae;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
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
 * 模块边界规则的起点（ArchUnit）。
 *
 * <p>规划要求 6 条硬规则 + 4 条白名单增补；M0 只有骨架，先落不依赖具体业务包的 3 条通用规则，
 * M1 起随模块出现逐个补齐（例如“只能依赖白名单模块”“ai/rule 不依赖业务模块”“外部调用只在 ai.infra”）。</p>
 */
@AnalyzeClasses(packages = "com.sae", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    /** 控制器只能出现在各模块的 api 包（外部入口收敛，便于统一鉴权/审计/问题详情）。 */
    @ArchTest
    static final ArchRule controllersLiveInApiPackages = classes()
            .that().areAnnotatedWith(RestController.class)
            .should().resideInAPackage("..api..");

    /** domain 是纯 Java 领域规则：不得依赖 Web、持久化或框架事务。 */
    @ArchTest
    static final ArchRule domainIsFrameworkFree = noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat(DescribedPredicate.describe("framework web/jdbc/tx types",
                    (JavaClass c) -> c.getPackageName().startsWith("org.springframework.web")
                            || c.getPackageName().startsWith("org.springframework.jdbc")
                            || c.getPackageName().startsWith("org.apache.ibatis")
                            || c.getPackageName().startsWith("com.baomidou.mybatisplus")))
            .allowEmptyShould(true);

    /** 事务边界只在 app 层（domain 与 infra 不写 @Transactional）。 */
    @ArchTest
    static final ArchRule transactionalOnlyInAppLayer = noClasses()
            .that().resideOutsideOfPackage("..app..")
            .should().beAnnotatedWith(Transactional.class)
            .allowEmptyShould(true);
}
