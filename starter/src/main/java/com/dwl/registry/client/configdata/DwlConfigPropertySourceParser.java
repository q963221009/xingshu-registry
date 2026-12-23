package com.dwl.registry.client.configdata;

import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 统一多格式配置解析器（与星枢服务端及控制台支持的 8 种格式完全对齐）。
 * <p>支持格式：{@code yaml}（含 {@code yml}）、{@code properties}、{@code json}、
 * {@code xml}（禁用 DOCTYPE/外部实体以防 XXE）、{@code toml}、{@code ini}、{@code html}、{@code text}。</p>
 * <p>对于 {@code html}/{@code text} 等非键值文本，安全封装为单键 {@link MapPropertySource}，
 * 避免 Spring Boot 启动解析失败，同时 {@link RegistryConfigListener} 仍可接收完整原文。</p>
 */
public final class DwlConfigPropertySourceParser {

    private static final YamlPropertySourceLoader YAML_LOADER = new YamlPropertySourceLoader();
    private static final PropertiesPropertySourceLoader PROPS_LOADER = new PropertiesPropertySourceLoader();

    private DwlConfigPropertySourceParser() {
    }

    /**
     * 规范化配置格式标识；当 {@code contentType} 为空时按 {@code dataId} 后缀自动推断。
     */
    public static String resolveFormat(String dataId, String contentType) {
        String raw = contentType == null ? "" : contentType.trim().toLowerCase(Locale.ROOT);
        if (!raw.isEmpty()) {
            return switch (raw) {
                case "yml", "yaml", "application/yaml", "text/yaml" -> "yaml";
                case "prop", "props", "properties", "text/x-java-properties" -> "properties";
                case "json", "application/json" -> "json";
                case "xml", "application/xml", "text/xml" -> "xml";
                case "toml", "application/toml" -> "toml";
                case "ini", "conf", "cfg" -> "ini";
                case "html", "htm", "text/html" -> "html";
                case "text", "txt", "plain", "text/plain" -> "text";
                default -> raw;
            };
        }
        String did = dataId == null ? "" : dataId.trim().toLowerCase(Locale.ROOT);
        int dot = did.lastIndexOf('.');
        if (dot >= 0 && dot < did.length() - 1) {
            String ext = did.substring(dot + 1);
            return switch (ext) {
                case "yml", "yaml" -> "yaml";
                case "properties", "props" -> "properties";
                case "json" -> "json";
                case "xml" -> "xml";
                case "toml" -> "toml";
                case "ini", "conf", "cfg" -> "ini";
                case "html", "htm" -> "html";
                default -> "text";
            };
        }
        return "yaml";
    }

    /**
     * 将远端配置内容解析为 Spring {@link PropertySource} 列表。
     */
    public static List<PropertySource<?>> parse(String sourceName,
                                                String dataId,
                                                String contentType,
                                                String content) throws IOException {
        String format = resolveFormat(dataId, contentType);
        String text = content == null ? "" : content;
        if (text.isBlank()) {
            return List.of(new MapPropertySource(sourceName, Collections.emptyMap()));
        }

        byte[] raw = text.getBytes(StandardCharsets.UTF_8);
        ByteArrayResource resource = new ByteArrayResource(raw, sourceName);

        return switch (format) {
            case "properties" -> {
                List<PropertySource<?>> loaded = PROPS_LOADER.load(sourceName, resource);
                yield loaded.isEmpty() ? List.of(new MapPropertySource(sourceName, Collections.emptyMap())) : loaded;
            }
            case "yaml", "json" -> {
                // JSON 是 YAML 1.2 的严格子集，YamlPropertySourceLoader 可无损解析为点分键 PropertySource
                List<PropertySource<?>> loaded = YAML_LOADER.load(sourceName, resource);
                yield loaded.isEmpty() ? List.of(new MapPropertySource(sourceName, Collections.emptyMap())) : loaded;
            }
            case "xml" -> {
                Map<String, Object> flat = parseXmlSafely(text);
                if (dataId != null && !dataId.isBlank()) {
                    flat.put("dwl.registry.raw." + dataId.trim(), text);
                }
                yield List.of(new MapPropertySource(sourceName, flat));
            }
            case "toml" -> {
                Map<String, Object> flat = parseToml(text);
                yield List.of(new MapPropertySource(sourceName, flat));
            }
            case "ini" -> {
                Map<String, Object> flat = parseIni(text);
                yield List.of(new MapPropertySource(sourceName, flat));
            }
            case "html", "text" -> {
                Map<String, Object> map = new LinkedHashMap<>();
                String rawKey = (dataId != null && !dataId.isBlank())
                        ? "dwl.registry.raw." + dataId.trim()
                        : "dwl.registry.raw.content";
                map.put(rawKey, text);
                yield List.of(new MapPropertySource(sourceName, map));
            }
            default -> {
                List<PropertySource<?>> loaded = YAML_LOADER.load(sourceName, resource);
                yield loaded.isEmpty() ? List.of(new MapPropertySource(sourceName, Collections.emptyMap())) : loaded;
            }
        };
    }

    /**
     * 使用严格禁用 DOCTYPE 与外部实体的 DOM 解析器解析 XML，防止 XXE 攻击。
     */
    static Map<String, Object> parseXmlSafely(String xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");

            Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            Element root = doc.getDocumentElement();
            Map<String, Object> out = new LinkedHashMap<>();
            if (root != null) {
                flattenXmlElement(root, root.getTagName(), out);
            }
            return out;
        } catch (Exception e) {
            throw new IOException("解析 XML 配置失败（已启用 XXE 安全防护）: " + e.getMessage(), e);
        }
    }

    private static void flattenXmlElement(Element el, String path, Map<String, Object> out) {
        NamedNodeMap attrs = el.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                out.put(path + "." + attr.getNodeName(), attr.getNodeValue());
            }
        }
        NodeList children = el.getChildNodes();
        Map<String, List<Element>> elementGroups = new LinkedHashMap<>();
        StringBuilder textBuf = new StringBuilder();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element ce = (Element) child;
                elementGroups.computeIfAbsent(ce.getTagName(), k -> new ArrayList<>()).add(ce);
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                textBuf.append(child.getNodeValue());
            }
        }
        if (elementGroups.isEmpty()) {
            String leaf = textBuf.toString().trim();
            if (!leaf.isEmpty()) {
                out.put(path, leaf);
            }
            return;
        }
        for (var entry : elementGroups.entrySet()) {
            String childName = entry.getKey();
            List<Element> list = entry.getValue();
            if (list.size() == 1) {
                flattenXmlElement(list.get(0), path + "." + childName, out);
            } else {
                for (int idx = 0; idx < list.size(); idx++) {
                    flattenXmlElement(list.get(idx), path + "." + childName + "[" + idx + "]", out);
                }
            }
        }
    }

    /**
     * 轻量 TOML 解析器：支持 {@code [section]} / {@code [a.b]}、行内注释、字符串、布尔、数字与简单数组。
     */
    static Map<String, Object> parseToml(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Integer> arrayTableCounts = new LinkedHashMap<>();
        String section = "";
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = stripTrailingComment(rawLine, '#').trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                String hdr = line;
                boolean isArrayTable = hdr.startsWith("[[") && hdr.endsWith("]]");
                hdr = isArrayTable ? hdr.substring(2, hdr.length() - 2).trim() : hdr.substring(1, hdr.length() - 1).trim();
                String clean = hdr.replace("\"", "").replace("'", "");
                if (isArrayTable) {
                    int idx = arrayTableCounts.getOrDefault(clean, 0);
                    arrayTableCounts.put(clean, idx + 1);
                    section = clean + "[" + idx + "]";
                } else {
                    section = clean;
                }
                continue;
            }
            int eq = findUnquotedEquals(line);
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim().replace("\"", "").replace("'", "");
            String valRaw = line.substring(eq + 1).trim();
            String fullKey = section.isEmpty() ? key : section + "." + key;
            out.put(fullKey, parseTomlValue(valRaw));
        }
        return out;
    }

    /**
     * 轻量 INI 解析器：支持 {@code [section]}、{@code ;}/{@code #} 注释与 {@code key=value}。
     */
    static Map<String, Object> parseIni(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        String section = "";
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length() - 1).trim();
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String key = line.substring(0, eq).trim();
            String val = stripTrailingComment(line.substring(eq + 1), ';');
            val = stripTrailingComment(val, '#').trim();
            if ((val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2)
                    || (val.startsWith("'") && val.endsWith("'") && val.length() >= 2)) {
                val = val.substring(1, val.length() - 1);
            }
            String fullKey = section.isEmpty() ? key : section + "." + key;
            out.put(fullKey, val);
        }
        return out;
    }

    private static Object parseTomlValue(String raw) {
        if (raw.length() >= 2 && ((raw.startsWith("\"") && raw.endsWith("\""))
                || (raw.startsWith("'") && raw.endsWith("'")))) {
            return unescapeTomlString(raw.substring(1, raw.length() - 1));
        }
        if ("true".equalsIgnoreCase(raw)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(raw)) return Boolean.FALSE;
        if (raw.startsWith("[") && raw.endsWith("]")) {
            String inner = raw.substring(1, raw.length() - 1).trim();
            if (inner.isEmpty()) return List.of();
            List<Object> arr = new ArrayList<>();
            for (String item : splitTopLevelComma(inner)) {
                String t = item.trim();
                if (!t.isEmpty()) arr.add(parseTomlValue(t));
            }
            return arr;
        }
        String numeric = raw.replace("_", "");
        try {
            if (numeric.contains(".") || numeric.contains("e") || numeric.contains("E")) {
                return Double.parseDouble(numeric);
            }
            return Long.parseLong(numeric);
        } catch (NumberFormatException ignored) {
            return raw;
        }
    }

    private static String unescapeTomlString(String s) {
        return s.replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
                .replace("\\\"", "\"")
                .replace("\\\\", "\\");
    }

    private static String stripTrailingComment(String line, char marker) {
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\' && inDouble && i + 1 < line.length()) {
                i++;
                continue;
            }
            if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == marker && !inDouble && !inSingle) return line.substring(0, i);
        }
        return line;
    }

    private static int findUnquotedEquals(String line) {
        boolean inDouble = false;
        boolean inSingle = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (c == '=' && !inDouble && !inSingle) return i;
        }
        return -1;
    }

    private static List<String> splitTopLevelComma(String inner) {
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inDouble = false;
        boolean inSingle = false;
        int depth = 0;
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '\\' && inDouble && i + 1 < inner.length()) {
                cur.append(c).append(inner.charAt(++i));
                continue;
            }
            if (c == '"' && !inSingle) inDouble = !inDouble;
            else if (c == '\'' && !inDouble) inSingle = !inSingle;
            else if (!inDouble && !inSingle) {
                if (c == '[') depth++;
                else if (c == ']' && depth > 0) depth--;
                else if (c == ',' && depth == 0) {
                    parts.add(cur.toString());
                    cur.setLength(0);
                    continue;
                }
            }
            cur.append(c);
        }
        if (cur.length() > 0) parts.add(cur.toString());
        return parts;
    }
}
