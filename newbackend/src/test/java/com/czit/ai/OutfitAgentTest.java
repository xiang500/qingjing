package com.czit.ai;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.czit.ai.tool.AgentTool;
import com.czit.ai.tool.AgentToolRegistry;
import com.czit.entity.Clothing;
import com.czit.mapper.ClothingMapper;
import com.czit.mapper.UserMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;

class OutfitAgentTest {
    static final long USER = 17L;
    private final ObjectMapper json = new ObjectMapper();
    private List<Clothing> inventory = List.of();
    private final ClothingMapper closet = fake(ClothingMapper.class, "selectList", () -> inventory);
    private final UserMapper users = fake(UserMapper.class, "selectById", () -> null);
    private final OutfitKnowledge knowledge = new OutfitKnowledge(json, null);

    @BeforeAll static void initializeMapperMetadata() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        assistant.setCurrentNamespace(ClothingMapper.class.getName());
        TableInfoHelper.initTableInfo(assistant, Clothing.class);
    }

    @Test void validatesOwnedRecommendationsAndRequiresAnOutfit() {
        var agent = agent(List.of());
        inventory = List.of(item(1, USER, "TOP"), item(2, USER, "BOTTOM"));
        var result = agent.validateRecommendation(USER, """
                {"itemIds":[1,2,1],"score":120,"name":"通勤"}
                """);
        assertNotNull(result);
        assertEquals(2, ((List<?>) result.get("items")).size());
        assertEquals(100, result.get("score"));
        assertNull(agent.validateRecommendation(USER, "{\"itemIds\":[1]}"));
        assertNull(agent.validateRecommendation(USER, "{\"itemIds\":[1,99]}"));
        assertNull(agent.validateRecommendation(USER, "{\"itemIds\":[\"1\",2]}"));
        assertNull(agent.validateRecommendation(USER, "{\"itemIds\":[1.0,2]}"));
        inventory = List.of(item(1, USER, "TOP"), item(2, USER + 1, "BOTTOM"));
        assertNull(agent.validateRecommendation(USER, "{\"itemIds\":[1,2]}"));
    }

    @Test void oversizedToolReturnsValidJsonAndDiscoversLaterShortItems() throws Exception {
        var agent = agent(List.of());
        String body = agent.boundedToolJson(Map.of("matched", 2, "items",
                List.of(Map.of("name", "长".repeat(7500)), Map.of("name", "短"))));
        assertTrue(body.length() <= 6000);
        var result = json.readTree(body);
        assertTrue(result.path("truncated").asBoolean());
        assertEquals("短", result.path("items").get(0).path("name").asText());
    }

    @Test void toolReceivesServerIdentityAndInvalidRecommendationDoesNotEmitCard() {
        var observed = new ArrayList<Long>();
        var boundTool = new AgentTool() {
            public String name() { return "search_wardrobe"; }
            public String description() { return "fixture"; }
            public Map<String, Object> parameters() { return Map.of("type", "object"); }
            public Object execute(Map<String, Object> arguments) { throw new AssertionError("Expected explicit user"); }
            public Object executeForUser(long userId, Map<String, Object> arguments) {
                observed.add(userId);
                return Map.of("items", List.of());
            }
        };
        var rounds = new AtomicInteger();
        var client = new LlmClient() {
            public String name() { return "fixture"; }
            public void stream(List<Map<String, Object>> messages, List<Map<String, Object>> tools, LlmSink sink) {
                switch (rounds.getAndIncrement()) {
                    case 0 -> sink.toolCall(new LlmToolCall("w", "search_wardrobe", "{\"userId\":999}"));
                    case 1 -> sink.toolCall(new LlmToolCall("r", "recommend_outfit", "{\"itemIds\":[999]}"));
                    default -> assertTrue(messages.get(messages.size() - 1).get("content").toString().contains("false"));
                }
            }
        };
        var agent = agent(List.of(boundTool));
        var deltas = new ArrayList<String>();
        var result = agent.run(client, USER, "帮我搭一套", List.of(), new OutfitAgent.Listener() {
            public void status(String phase, String text) {}
            public void delta(String text) { deltas.add(text); }
        });
        assertEquals(List.of(USER), observed);
        assertEquals(List.of("search_wardrobe", "recommend_outfit"), result.usedTools());
        assertNull(result.recommendation());
        assertTrue(result.content().contains("没能核对"));
        assertEquals(result.content(), String.join("", deltas));
    }

    private OutfitAgent agent(List<AgentTool> tools) {
        return new OutfitAgent(null, new AgentToolRegistry(tools), knowledge, closet, users, new AiProperties(), json);
    }

    private static <T> T fake(Class<T> type, String supported, java.util.function.Supplier<Object> result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type },
                (proxy, method, arguments) -> {
                    if (!supported.equals(method.getName())) throw new AssertionError(method);
                    return result.get();
                }));
    }

    private static Clothing item(long id, long owner, String category) {
        var item = new Clothing();
        item.setId(id);
        item.setUserId(owner);
        item.setName("fixture");
        item.setCategory(category);
        return item;
    }
}
