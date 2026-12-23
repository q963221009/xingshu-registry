package com.dwl.registry.client;

import com.dwl.registry.client.configdata.DwlConfigPropertySourceParser;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.PropertySource;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DwlConfigPropertySourceParserTest {

    @Test
    void parsesAllEightSupportedFormats() throws IOException {
        // 1. YAML
        List<PropertySource<?>> yaml = DwlConfigPropertySourceParser.parse(
                "s:yaml", "app.yml", "yaml", "server:\n  port: 9010\nfeature:\n  enabled: true\n");
        assertEquals(9010, yaml.get(0).getProperty("server.port"));
        assertEquals(true, yaml.get(0).getProperty("feature.enabled"));

        // 2. Properties
        List<PropertySource<?>> props = DwlConfigPropertySourceParser.parse(
                "s:props", "app.properties", "properties", "app.name=demo\napp.timeout=3000\n");
        assertEquals("demo", props.get(0).getProperty("app.name"));
        assertEquals("3000", props.get(0).getProperty("app.timeout"));

        // 3. JSON
        List<PropertySource<?>> json = DwlConfigPropertySourceParser.parse(
                "s:json", "routes.json", "json", "{\"rate\":{\"qps\":250},\"mode\":\"gray\"}");
        assertEquals(250, json.get(0).getProperty("rate.qps"));
        assertEquals("gray", json.get(0).getProperty("mode"));

        // 4. XML
        List<PropertySource<?>> xml = DwlConfigPropertySourceParser.parse(
                "s:xml", "rules.xml", "xml", "<config env=\"prod\"><pool><max>32</max></pool></config>");
        assertEquals("prod", xml.get(0).getProperty("config.env"));
        assertEquals("32", xml.get(0).getProperty("config.pool.max"));
        assertNotNull(xml.get(0).getProperty("dwl.registry.raw.rules.xml"));

        // 5. TOML
        List<PropertySource<?>> toml = DwlConfigPropertySourceParser.parse(
                "s:toml", "service.toml", "toml",
                "# 注释\ntitle = \"xingshu\"\n[cache]\nttl = 60 # 秒\nenabled = true\ntags = [\"a\", \"b\"]\n");
        assertEquals("xingshu", toml.get(0).getProperty("title"));
        assertEquals(60L, toml.get(0).getProperty("cache.ttl"));
        assertEquals(true, toml.get(0).getProperty("cache.enabled"));
        assertEquals(List.of("a", "b"), toml.get(0).getProperty("cache.tags"));

        // 6. INI
        List<PropertySource<?>> ini = DwlConfigPropertySourceParser.parse(
                "s:ini", "agent.ini", "ini", "; 注释\n[grpc]\nhost = 127.0.0.1\nport = 9009\n");
        assertEquals("127.0.0.1", ini.get(0).getProperty("grpc.host"));
        assertEquals("9009", ini.get(0).getProperty("grpc.port"));

        // 7. HTML
        String htmlText = "<!doctype html><html><body>hello</body></html>";
        List<PropertySource<?>> html = DwlConfigPropertySourceParser.parse(
                "s:html", "notice.html", "html", htmlText);
        assertEquals(htmlText, html.get(0).getProperty("dwl.registry.raw.notice.html"));
        assertNull(html.get(0).getProperty("content"));

        // 8. TEXT（多份文本配置互不覆盖）
        String plain = "line-1\nline-2";
        List<PropertySource<?>> text = DwlConfigPropertySourceParser.parse(
                "s:text", "banner.txt", "text", plain);
        assertEquals(plain, text.get(0).getProperty("dwl.registry.raw.banner.txt"));
        assertNull(text.get(0).getProperty("content"));

        // 9. TOML [[array-of-tables]] 多条目索引不覆盖
        List<PropertySource<?>> tomlArr = DwlConfigPropertySourceParser.parse(
                "s:tomlArr", "cluster.toml", "toml",
                "[[servers]]\nhost = \"n1\"\n[[servers]]\nhost = \"n2\"\n");
        assertEquals("n1", tomlArr.get(0).getProperty("servers[0].host"));
        assertEquals("n2", tomlArr.get(0).getProperty("servers[1].host"));
    }

    @Test
    void handlesBlankContentAndInfersFormatFromExtension() throws IOException {
        List<PropertySource<?>> empty = DwlConfigPropertySourceParser.parse("s:empty", "a.yaml", "yaml", "   ");
        assertEquals(1, empty.size());
        assertEquals("json", DwlConfigPropertySourceParser.resolveFormat("feature.json", ""));
        assertEquals("toml", DwlConfigPropertySourceParser.resolveFormat("settings.toml", null));
        assertEquals("ini", DwlConfigPropertySourceParser.resolveFormat("client.ini", ""));
        assertEquals("xml", DwlConfigPropertySourceParser.resolveFormat("policy.xml", ""));
        assertEquals("html", DwlConfigPropertySourceParser.resolveFormat("tpl.html", ""));
        assertEquals("text", DwlConfigPropertySourceParser.resolveFormat("readme.txt", ""));
    }

    @Test
    void blocksXmlExternalEntityInjection() {
        String xxe = "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><root>&xxe;</root>";
        IOException ex = assertThrows(IOException.class, () ->
                DwlConfigPropertySourceParser.parse("s:xxe", "bad.xml", "xml", xxe));
        assertTrue(ex.getMessage().contains("XXE"));
    }
}
