package com.sae.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sae.ai.infra.AiProperties;
import com.sae.ai.infra.AiProperties.ModelProfile;
import com.sae.ai.infra.AiProperties.ResolvedProfile;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 统一模型档案配置单测（m8-spec §2.1）：resolveProfile 的默认扁平回落、具名档案解析、档案字段空串回落扁平、
 * 未知档案名启动失败、partial 标志与缺失项提示。
 */
class AiProfilesTest {

    private static final String FLAT_BASE_URL = "https://flat.example.com/v1";
    private static final String FLAT_API_KEY = "flat-key";
    private static final String FLAT_CHAT_MODEL = "flat-chat";
    private static final String FLAT_EMBED_MODEL = "flat-embed";

    private static AiProperties props(String chatProfile, Map<String, ModelProfile> profiles) {
        return new AiProperties("REAL", FLAT_BASE_URL, FLAT_API_KEY, FLAT_CHAT_MODEL, FLAT_EMBED_MODEL,
                1024, 32, 8, 2, 1500, 5000, 25000, 300, 24, 500_000L, 300, true, chatProfile, profiles);
    }

    private static Map<String, ModelProfile> profiles(String name, ModelProfile profile) {
        Map<String, ModelProfile> map = new LinkedHashMap<>();
        map.put(name, profile);
        return map;
    }

    @Test
    void defaultWithoutProfilesFallsBackToFlatFields() {
        ResolvedProfile resolved = props(null, null).resolveProfile();

        assertThat(resolved.profileName()).isEqualTo("default");
        assertThat(resolved.baseUrl()).isEqualTo(FLAT_BASE_URL);
        assertThat(resolved.apiKey()).isEqualTo(FLAT_API_KEY);
        assertThat(resolved.chatModel()).isEqualTo(FLAT_CHAT_MODEL);
        assertThat(resolved.embeddingModel()).isEqualTo(FLAT_EMBED_MODEL);
        assertThat(resolved.partial()).isFalse();
    }

    @Test
    void blankChatProfileAndEmptyProfilesFallBackToDefaultFlat() {
        ResolvedProfile blankName = props("   ", Map.of()).resolveProfile();
        ResolvedProfile explicitDefault = props("default", Map.of()).resolveProfile();

        assertThat(blankName.profileName()).isEqualTo("default");
        assertThat(blankName.chatModel()).isEqualTo(FLAT_CHAT_MODEL);
        assertThat(explicitDefault.profileName()).isEqualTo("default");
        assertThat(explicitDefault.baseUrl()).isEqualTo(FLAT_BASE_URL);
    }

    @Test
    void namedProfileIsResolvedInsteadOfFlatFields() {
        Map<String, ModelProfile> map = profiles("deepseek",
                new ModelProfile("https://api.deepseek.com/v1", "deepseek-key", "deepseek-chat", "deepseek-embed"));

        ResolvedProfile resolved = props("deepseek", map).resolveProfile();

        assertThat(resolved.profileName()).isEqualTo("deepseek");
        assertThat(resolved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(resolved.apiKey()).isEqualTo("deepseek-key");
        assertThat(resolved.chatModel()).isEqualTo("deepseek-chat");
        assertThat(resolved.embeddingModel()).isEqualTo("deepseek-embed");
        assertThat(resolved.partial()).isFalse();
    }

    @Test
    void defaultNamedProfileOverridesFlatFields() {
        Map<String, ModelProfile> map = profiles("default",
                new ModelProfile("https://profile.example.com/v1", "", "", ""));

        ResolvedProfile resolved = props("default", map).resolveProfile();

        assertThat(resolved.profileName()).isEqualTo("default");
        // 非空档案字段覆盖扁平字段；空串字段回落扁平字段
        assertThat(resolved.baseUrl()).isEqualTo("https://profile.example.com/v1");
        assertThat(resolved.apiKey()).isEqualTo(FLAT_API_KEY);
        assertThat(resolved.chatModel()).isEqualTo(FLAT_CHAT_MODEL);
        assertThat(resolved.embeddingModel()).isEqualTo(FLAT_EMBED_MODEL);
        assertThat(resolved.partial()).isFalse();
    }

    @Test
    void blankProfileFieldsFallBackToFlatFieldsIndividually() {
        Map<String, ModelProfile> map = profiles("qwen",
                new ModelProfile("  ", "qwen-key", "", "qwen-embed"));

        ResolvedProfile resolved = props("qwen", map).resolveProfile();

        assertThat(resolved.profileName()).isEqualTo("qwen");
        assertThat(resolved.baseUrl()).isEqualTo(FLAT_BASE_URL);
        assertThat(resolved.apiKey()).isEqualTo("qwen-key");
        assertThat(resolved.chatModel()).isEqualTo(FLAT_CHAT_MODEL);
        assertThat(resolved.embeddingModel()).isEqualTo("qwen-embed");
        assertThat(resolved.partial()).isFalse();
    }

    @Test
    void unknownExplicitProfileFailsFastWithChineseMessage() {
        IllegalStateException ex = catchThrowableOfType(
                () -> props("deepseek", Map.of()).resolveProfile(), IllegalStateException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("sae.ai.chat-profile 指向不存在的模型档案：deepseek");
    }

    @Test
    void unknownExplicitProfileFailsFastEvenWhenOtherProfilesExist() {
        Map<String, ModelProfile> map = profiles("qwen", new ModelProfile("", "", "qwen-chat", ""));

        IllegalStateException ex = catchThrowableOfType(
                () -> props("deepseek", map).resolveProfile(), IllegalStateException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.getMessage()).contains("deepseek").contains("qwen");
    }

    @Test
    void nullProfilesWithDefaultNameFallsBackToFlat() {
        ResolvedProfile resolved = props("default", null).resolveProfile();

        assertThat(resolved.profileName()).isEqualTo("default");
        assertThat(resolved.baseUrl()).isEqualTo(FLAT_BASE_URL);
    }

    @Test
    void partialFlagIsTrueWhenAnyRequiredFieldMissing() {
        AiProperties noKey = new AiProperties("REAL", FLAT_BASE_URL, "", FLAT_CHAT_MODEL, FLAT_EMBED_MODEL,
                1024, 32, 8, 2, 1500, 5000, 25000, 300, 24, 500_000L, 300, true, null, null);
        ResolvedProfile resolved = noKey.resolveProfile();

        assertThat(resolved.partial()).isTrue();
        assertThat(resolved.missingFields()).containsExactly("api-key（AI_API_KEY）");
    }

    @Test
    void partialFlagIsTrueWhenAllFieldsBlank() {
        AiProperties empty = new AiProperties("STUB", "", "", "", "",
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0L, 0, true, "default", Map.of());

        ResolvedProfile resolved = empty.resolveProfile();

        assertThat(resolved.partial()).isTrue();
        assertThat(resolved.missingFields()).hasSize(4);
        assertThat(empty.embeddingDim()).isEqualTo(1024);
        assertThat(empty.aiMode()).isEqualTo(com.sae.ai.infra.AiMode.STUB);
    }

    @Test
    void partialFlagIsTrueWhenProfileFallsBackToBlankFlatFields() {
        Map<String, ModelProfile> map = profiles("qwen",
                new ModelProfile("https://qwen.example.com/v1", "", "qwen-chat", "qwen-embed"));
        AiProperties props = new AiProperties("REAL", "", "", "", "",
                1024, 32, 8, 2, 1500, 5000, 25000, 300, 24, 500_000L, 300, true, "qwen", map);

        ResolvedProfile resolved = props.resolveProfile();

        assertThat(resolved.baseUrl()).isEqualTo("https://qwen.example.com/v1");
        assertThat(resolved.chatModel()).isEqualTo("qwen-chat");
        assertThat(resolved.partial()).isTrue();
        assertThat(resolved.missingFields()).containsExactly("api-key（AI_API_KEY）");
    }

    @Test
    void profileFieldsAreTrimmedAndNullTreatedAsBlank() {
        ModelProfile profile = new ModelProfile("  https://x.example.com/v1 ", null, "  m1 ", null);

        assertThat(profile.baseUrl()).isEqualTo("https://x.example.com/v1");
        assertThat(profile.apiKey()).isEmpty();
        assertThat(profile.chatModel()).isEqualTo("m1");
        assertThat(profile.embeddingModel()).isEmpty();
    }

    @Test
    void springBinderBindsChatProfileAndProfilesMapFromProperties() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("sae.ai.mode", "REAL");
        source.put("sae.ai.chat-profile", "deepseek");
        source.put("sae.ai.base-url", FLAT_BASE_URL);
        source.put("sae.ai.api-key", FLAT_API_KEY);
        source.put("sae.ai.chat-model", FLAT_CHAT_MODEL);
        source.put("sae.ai.embedding-model", FLAT_EMBED_MODEL);
        source.put("sae.ai.profiles.default.base-url", FLAT_BASE_URL);
        source.put("sae.ai.profiles.deepseek.base-url", "https://api.deepseek.com/v1");
        source.put("sae.ai.profiles.deepseek.chat-model", "deepseek-chat");
        AiProperties bound = new org.springframework.boot.context.properties.bind.Binder(
                org.springframework.boot.context.properties.source.ConfigurationPropertySources.from(
                        new org.springframework.core.env.MapPropertySource("test", source)))
                .bind("sae.ai", org.springframework.boot.context.properties.bind.Bindable.of(AiProperties.class))
                .get();

        ResolvedProfile resolved = bound.resolveProfile();

        assertThat(bound.chatProfile()).isEqualTo("deepseek");
        assertThat(bound.profiles()).containsKeys("default", "deepseek");
        assertThat(resolved.profileName()).isEqualTo("deepseek");
        assertThat(resolved.baseUrl()).isEqualTo("https://api.deepseek.com/v1");
        assertThat(resolved.chatModel()).isEqualTo("deepseek-chat");
        // 档案内空字段回落扁平字段
        assertThat(resolved.apiKey()).isEqualTo(FLAT_API_KEY);
        assertThat(resolved.embeddingModel()).isEqualTo(FLAT_EMBED_MODEL);
        assertThat(resolved.partial()).isFalse();
    }

    @Test
    void chatProfileIsTrimmedOnBinding() {
        AiProperties props = props("  deepseek  ", profiles("deepseek",
                new ModelProfile("https://api.deepseek.com", "k", "c", "e")));

        ResolvedProfile resolved = props.resolveProfile();

        assertThat(props.chatProfile()).isEqualTo("deepseek");
        assertThat(resolved.profileName()).isEqualTo("deepseek");
        assertThat(resolved.chatModel()).isEqualTo("c");
    }
}
