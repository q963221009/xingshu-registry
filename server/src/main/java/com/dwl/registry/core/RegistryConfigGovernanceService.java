package com.dwl.registry.core;

import com.dwl.registry.model.ConfigEntry;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import tools.jackson.databind.ObjectMapper;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 星枢配置防错治理与跨环境键级漂移分析引擎：
 * <ul>
 *   <li><b>多格式发前语法 Lint + 密钥防泄露扫描</b>：覆盖 YAML / Properties / JSON / XML（防 XXE）/ TOML / INI / HTML / Text 8 种格式，
 *       并实时扫描高危明文凭据，拦截未开启 ML-KEM-768 加密却落库明文凭据的风险；</li>
 *   <li><b>跨命名空间键级对比（Cross-Namespace Key Diff）</b>：将两个命名空间（如 {@code dev} 与 {@code prod}）的
 *       YAML / Properties / JSON / XML / TOML / INI 扁平化为点分键路径，精确输出漂移矩阵。</li>
 * </ul>
 */
@Service
public class RegistryConfigGovernanceService {

    private static final Pattern PAT_PRIVATE_KEY = Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----");
    private static final Pattern PAT_AWS_AK = Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b");
    private static final Pattern PAT_GITHUB_PAT = Pattern.compile("\\b(ghp|gho|ghu|ghs|ghr|github_pat)_[A-Za-z0-9_]{20,}\\b");
    private static final Pattern PAT_SK_KEY = Pattern.compile("\\bsk-[A-Za-z0-9_-]{20,}\\b");
    private static final Pattern PAT_JDBC_INLINE_PWD = Pattern.compile("(?i)(postgres|mysql|redis|amqp)://[^\\s:@]+:[^\\s@]{4,}@");
    private static final Pattern PAT_PLAIN_SECRET_LINE = Pattern.compile(
            "(?i)^\\s*([\\w.-]*(?:password|passwd|secret|api[-_]?key|access[-_]?key|private[-_]?key|token)[\\w.-]*)\\s*[:=]\\s*['\"]?([^'\"\\s#]+)['\"]?");
    private static final Pattern PAT_SENSITIVE_KEY = Pattern.compile(
            "(?i)(password|passwd|secret|token|key|ak|sk|credential|private)");
    private static final Pattern PAT_JSON_LINE = Pattern.compile("(?i)line\\s*[:=]?\\s*(\\d+)");
    private static final Pattern PAT_HTML_TAG = Pattern.compile("<(/?)([a-zA-Z][a-zA-Z0-9:-]*)(?:[^<>\"']|\"[^\"]*\"|'[^']*')*(/?)>");
    private static final Set<String> HTML_VOID_TAGS = Set.of(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr"
    );

    private final RegistryConfigStore configStore;
    private final ObjectMapper mapper;

    public RegistryConfigGovernanceService(RegistryConfigStore configStore, ObjectMapper mapper) {
        this.configStore = configStore;
        this.mapper = mapper;
    }

    /**
     * 配置发前语法校验 + 明文凭据泄露扫描。
     */
    public Map<String, Object> lintConfig(String content, String contentType, boolean encrypted) {
        String body = content == null ? "" : content;
        String type = RegistryConfigStore.normalizeContentType(contentType, "");
        List<Map<String, Object>> issues = new ArrayList<>();
        boolean syntaxOk = true;

        // 1. 严格语法校验（8 种格式）
        try {
            switch (type) {
                case "json" -> {
                    if (!body.isBlank()) mapper.readTree(body);
                }
                case "yaml" -> {
                    if (!body.isBlank()) {
                        LoaderOptions opts = new LoaderOptions();
                        opts.setAllowDuplicateKeys(false);
                        Yaml yaml = new Yaml(new SafeConstructor(opts));
                        for (Object ignored : yaml.loadAll(body)) {
                            // 遍历全部多文档 YAML 节点确认无语法错误与重复键
                        }
                    }
                }
                case "properties" -> {
                    Properties p = new Properties();
                    p.load(new StringReader(body));
                }
                case "xml" -> {
                    if (!body.isBlank()) parseXmlSafe(body);
                }
                case "toml" -> syntaxOk = validateToml(body, issues);
                case "ini" -> syntaxOk = validateIni(body, issues);
                case "html" -> validateHtml(body, issues);
                case "text" -> {
                    // 纯文本跳过结构化语法解析，仅执行密钥防泄露规则
                }
                default -> {
                    if (!body.isBlank()) {
                        LoaderOptions opts = new LoaderOptions();
                        opts.setAllowDuplicateKeys(false);
                        Yaml yaml = new Yaml(new SafeConstructor(opts));
                        for (Object ignored : yaml.loadAll(body)) {
                            // 默认 YAML 安全校验
                        }
                    }
                }
            }
        } catch (MarkedYAMLException e) {
            syntaxOk = false;
            int line = e.getProblemMark() == null ? 0 : e.getProblemMark().getLine() + 1;
            issues.add(issue("ERROR", "SYNTAX_ERROR", line, "YAML 语法错误: " + e.getProblem()));
        } catch (SAXParseException e) {
            syntaxOk = false;
            int line = Math.max(0, e.getLineNumber());
            issues.add(issue("ERROR", "SYNTAX_ERROR", line, "XML 语法错误: " + e.getMessage()));
        } catch (Exception e) {
            syntaxOk = false;
            int line = extractLineFromMessage(e.getMessage());
            issues.add(issue("ERROR", "SYNTAX_ERROR", line, "配置语法错误 (" + type + "): " + e.getMessage()));
        }

        // 2. 行级密钥防泄露与安全规范扫描
        String[] lines = body.split("\\r?\\n");
        int secretFindings = 0;
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) continue;

            if (PAT_PRIVATE_KEY.matcher(line).find()) {
                secretFindings++;
                issues.add(issue("ERROR", "PRIVATE_KEY_LEAK", lineNo, "检测到 PEM 私钥原文，请改用 K8s Secret 或外部 KMS 注入"));
                continue;
            }
            if (PAT_AWS_AK.matcher(line).find() || PAT_GITHUB_PAT.matcher(line).find() || PAT_SK_KEY.matcher(line).find()) {
                secretFindings++;
                issues.add(issue(encrypted ? "WARN" : "ERROR", "HIGH_ENTROPY_TOKEN", lineNo,
                        encrypted ? "检测到高危 API Token，已受 ML-KEM-768 加密保护，建议定期轮换"
                                : "未加密配置中检测到明文 API Token / PAT，请立即开启 ML-KEM-768 抗量子加密落库"));
                continue;
            }
            if (PAT_JDBC_INLINE_PWD.matcher(line).find()) {
                secretFindings++;
                issues.add(issue(encrypted ? "WARN" : "ERROR", "URI_INLINE_PASSWORD", lineNo,
                        "检测到连接串内联明文密码，建议改用环境变量占位符 ${ENV_VAR} 或开启 PQC 加密"));
                continue;
            }
            Matcher m = PAT_PLAIN_SECRET_LINE.matcher(line);
            if (m.find()) {
                String val = m.group(2);
                boolean isSafePlaceholder = val.startsWith("${") || val.startsWith("enc:") || val.equalsIgnoreCase("null")
                        || val.equalsIgnoreCase("true") || val.equalsIgnoreCase("false")
                        || val.contains("******") || val.startsWith("<");
                if (!isSafePlaceholder && !encrypted) {
                    secretFindings++;
                    issues.add(issue("WARN", "PLAINTEXT_SENSITIVE_FIELD", lineNo,
                            "敏感字段 [" + m.group(1) + "] 为明文且未开启 PQC 加密落库，强烈建议勾选 ML-KEM-768 加密"));
                }
            }
        }

        long errCnt = issues.stream().filter(it -> "ERROR".equals(it.get("severity"))).count();
        long warnCnt = issues.stream().filter(it -> "WARN".equals(it.get("severity"))).count();
        String verdict = errCnt > 0 ? "BLOCKED" : (warnCnt > 0 ? "WARN" : "PASS");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("verdict", verdict);
        out.put("syntaxValid", syntaxOk);
        out.put("errorCount", errCnt);
        out.put("warnCount", warnCnt);
        out.put("secretFindingCount", secretFindings);
        out.put("lineCount", lines.length);
        out.put("issues", issues);
        return out;
    }

    /**
     * 跨命名空间键级对比（如 dev vs prod）：支持单配置 dataId 深度键级 Diff，或整空间配置清单 Diff。
     */
    public Map<String, Object> diffAcrossNamespaces(String sourceNs, String targetNs, String groupName,
                                                    String dataId, boolean maskSensitive) {
        String srcNs = normNs(sourceNs, "dev");
        String dstNs = normNs(targetNs, "prod");
        String grp = (groupName == null || groupName.isBlank()) ? "DEFAULT_GROUP" : groupName.trim();

        if (dataId != null && !dataId.isBlank()) {
            ConfigEntry.Item src = configStore.getConfig(srcNs, grp, dataId.trim());
            ConfigEntry.Item dst = configStore.getConfig(dstNs, grp, dataId.trim());
            Map<String, String> srcMap = src == null ? Map.of() : flattenConfig(src.getContent(), src.getContentType());
            Map<String, String> dstMap = dst == null ? Map.of() : flattenConfig(dst.getContent(), dst.getContentType());

            Set<String> allKeys = new LinkedHashSet<>(srcMap.keySet());
            allKeys.addAll(dstMap.keySet());

            List<Map<String, Object>> rows = new ArrayList<>();
            int missingInTarget = 0, extraInTarget = 0, drifted = 0, matched = 0;
            for (String k : allKeys) {
                String sv = srcMap.get(k);
                String dv = dstMap.get(k);
                String status;
                if (sv != null && dv == null) {
                    status = "MISSING_IN_TARGET";
                    missingInTarget++;
                } else if (sv == null && dv != null) {
                    status = "EXTRA_IN_TARGET";
                    extraInTarget++;
                } else if (!Objects.equals(sv, dv)) {
                    status = "VALUE_DRIFTED";
                    drifted++;
                } else {
                    status = "MATCHED";
                    matched++;
                }
                boolean sensitive = maskSensitive && PAT_SENSITIVE_KEY.matcher(k).find();
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("key", k);
                r.put("status", status);
                r.put("sourceValue", sv == null ? "" : (sensitive ? "******" : sv));
                r.put("targetValue", dv == null ? "" : (sensitive ? "******" : dv));
                rows.add(r);
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("mode", "SINGLE_CONFIG_KEYS");
            out.put("sourceNamespace", srcNs);
            out.put("targetNamespace", dstNs);
            out.put("dataId", dataId.trim());
            out.put("totalKeys", rows.size());
            out.put("missingInTarget", missingInTarget);
            out.put("extraInTarget", extraInTarget);
            out.put("drifted", drifted);
            out.put("matched", matched);
            out.put("items", rows);
            return out;
        }

        // 整空间配置清单对比
        List<ConfigEntry.Item> srcList = configStore.listConfigs(srcNs, null, null, true);
        List<ConfigEntry.Item> dstList = configStore.listConfigs(dstNs, null, null, true);
        Map<String, ConfigEntry.Item> srcByKey = new LinkedHashMap<>();
        Map<String, ConfigEntry.Item> dstByKey = new LinkedHashMap<>();
        for (ConfigEntry.Item it : srcList) srcByKey.put(it.getGroupName() + "/" + it.getDataId(), it);
        for (ConfigEntry.Item it : dstList) dstByKey.put(it.getGroupName() + "/" + it.getDataId(), it);

        Set<String> all = new LinkedHashSet<>(srcByKey.keySet());
        all.addAll(dstByKey.keySet());
        List<Map<String, Object>> rows = new ArrayList<>();
        int missing = 0, extra = 0, drifted = 0, matched = 0;
        for (String key : all) {
            ConfigEntry.Item s = srcByKey.get(key);
            ConfigEntry.Item d = dstByKey.get(key);
            String status;
            if (s != null && d == null) {
                status = "MISSING_IN_TARGET";
                missing++;
            } else if (s == null && d != null) {
                status = "EXTRA_IN_TARGET";
                extra++;
            } else if (!Objects.equals(s.getMd5(), d.getMd5())) {
                status = "VALUE_DRIFTED";
                drifted++;
            } else {
                status = "MATCHED";
                matched++;
            }
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("key", key);
            r.put("status", status);
            r.put("sourceValue", s == null ? "-" : "v" + s.getRevision() + " (" + shortMd5(s.getMd5()) + ")");
            r.put("targetValue", d == null ? "-" : "v" + d.getRevision() + " (" + shortMd5(d.getMd5()) + ")");
            rows.add(r);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", "NAMESPACE_CATALOG");
        out.put("sourceNamespace", srcNs);
        out.put("targetNamespace", dstNs);
        out.put("totalKeys", rows.size());
        out.put("missingInTarget", missing);
        out.put("extraInTarget", extra);
        out.put("drifted", drifted);
        out.put("matched", matched);
        out.put("items", rows);
        return out;
    }

    public Map<String, String> flattenConfig(String content, String contentType) {
        Map<String, String> flat = new LinkedHashMap<>();
        if (content == null || content.isBlank()) return flat;
        String type = RegistryConfigStore.normalizeContentType(contentType, "");
        try {
            switch (type) {
                case "properties" -> {
                    Properties p = new Properties();
                    p.load(new StringReader(content));
                    for (String name : p.stringPropertyNames()) {
                        flat.put(name, p.getProperty(name));
                    }
                }
                case "json" -> {
                    Object parsed = mapper.readValue(content, Object.class);
                    flattenObject("", parsed, flat);
                }
                case "xml" -> {
                    Document doc = parseXmlSafe(content);
                    Element root = doc.getDocumentElement();
                    if (root != null) {
                        flattenXmlNode(root.getTagName(), root, flat);
                    }
                }
                case "toml", "ini" -> flattenSectionedKv(content, "toml".equals(type), flat);
                case "html", "text" -> flat.put("_raw", content);
                default -> {
                    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
                    int docIdx = 0;
                    for (Object doc : yaml.loadAll(content)) {
                        if (doc == null) continue;
                        String prefix = docIdx == 0 ? "" : ("doc" + docIdx + ".");
                        flattenObject(prefix, doc, flat);
                        docIdx++;
                    }
                }
            }
        } catch (Exception e) {
            flat.put("_raw", content);
        }
        return flat;
    }

    private Document parseXmlSafe(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        DocumentBuilder builder = dbf.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
            @Override
            public void error(SAXParseException e) throws SAXParseException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXParseException {
                throw e;
            }
        });
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private void flattenXmlNode(String path, Node node, Map<String, String> out) {
        NamedNodeMap attrs = node.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                out.put(path + "@" + attr.getNodeName(), attr.getNodeValue());
            }
        }
        NodeList children = node.getChildNodes();
        Map<String, Integer> childCounts = new LinkedHashMap<>();
        boolean hasElementChild = false;
        StringBuilder textBuf = new StringBuilder();
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            if (c.getNodeType() == Node.ELEMENT_NODE) {
                hasElementChild = true;
                String name = c.getNodeName();
                int idx = childCounts.getOrDefault(name, 0);
                childCounts.put(name, idx + 1);
                String childPath = idx == 0 ? (path + "." + name) : (path + "." + name + "[" + idx + "]");
                flattenXmlNode(childPath, c, out);
            } else if (c.getNodeType() == Node.TEXT_NODE || c.getNodeType() == Node.CDATA_SECTION_NODE) {
                textBuf.append(c.getNodeValue());
            }
        }
        String text = textBuf.toString().trim();
        if (!hasElementChild || !text.isEmpty()) {
            out.put(path, text);
        }
    }

    private boolean validateToml(String body, List<Map<String, Object>> issues) {
        boolean ok = true;
        String currentSection = "";
        Map<String, Set<String>> sectionKeys = new LinkedHashMap<>();
        String[] lines = body.split("\\r?\\n");
        boolean inMultiLineBasic = false;
        boolean inMultiLineLiteral = false;
        int bracketDepth = 0;

        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String raw = lines[i];
            if (inMultiLineBasic) {
                if (raw.contains("\"\"\"")) inMultiLineBasic = false;
                continue;
            }
            if (inMultiLineLiteral) {
                if (raw.contains("'''")) inMultiLineLiteral = false;
                continue;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;

            if (bracketDepth > 0) {
                bracketDepth += countUnquotedBracketDelta(trimmed);
                if (bracketDepth < 0) {
                    ok = false;
                    issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 数组括号多余闭合"));
                    bracketDepth = 0;
                }
                continue;
            }

            if (trimmed.startsWith("[")) {
                String stripped = stripInlineComment(trimmed).trim();
                boolean isArrayTable = stripped.startsWith("[[");
                String close = isArrayTable ? "]]" : "]";
                if (!stripped.endsWith(close)) {
                    ok = false;
                    issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 段标题未正确闭合"));
                    continue;
                }
                String secName = stripped.substring(isArrayTable ? 2 : 1, stripped.length() - close.length()).trim();
                if (secName.isEmpty()) {
                    ok = false;
                    issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 段名称不能为空"));
                    continue;
                }
                currentSection = secName;
                if (isArrayTable) {
                    sectionKeys.put(currentSection + "#" + lineNo, new LinkedHashSet<>());
                    currentSection = currentSection + "#" + lineNo;
                } else {
                    sectionKeys.computeIfAbsent(currentSection, k -> new LinkedHashSet<>());
                }
                continue;
            }

            int eqIdx = findUnquotedChar(trimmed, '=');
            if (eqIdx <= 0) {
                ok = false;
                issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 行缺少 '=' 键值分隔符"));
                continue;
            }
            String key = trimmed.substring(0, eqIdx).trim();
            String val = trimmed.substring(eqIdx + 1).trim();
            if (val.isEmpty()) {
                ok = false;
                issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 键 [" + key + "] 缺少值"));
                continue;
            }
            Set<String> keys = sectionKeys.computeIfAbsent(currentSection, k -> new LinkedHashSet<>());
            if (!keys.add(key)) {
                ok = false;
                issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 重复键: " + key));
            }

            if (val.startsWith("\"\"\"") && !val.substring(3).contains("\"\"\"")) {
                inMultiLineBasic = true;
            } else if (val.startsWith("'''") && !val.substring(3).contains("'''")) {
                inMultiLineLiteral = true;
            } else if (hasUnclosedQuote(stripInlineComment(val))) {
                ok = false;
                issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 字符串引号未闭合"));
            } else {
                int delta = countUnquotedBracketDelta(stripInlineComment(val));
                if (delta < 0) {
                    ok = false;
                    issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "TOML 数组括号多余闭合"));
                } else {
                    bracketDepth = delta;
                }
            }
        }
        if (inMultiLineBasic || inMultiLineLiteral) {
            ok = false;
            issues.add(issue("ERROR", "SYNTAX_ERROR", lines.length, "TOML 多行字符串未闭合"));
        }
        if (bracketDepth > 0) {
            ok = false;
            issues.add(issue("ERROR", "SYNTAX_ERROR", lines.length, "TOML 多行数组 '[' 未闭合"));
        }
        return ok;
    }

    private boolean validateIni(String body, List<Map<String, Object>> issues) {
        boolean ok = true;
        String[] lines = body.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            int lineNo = i + 1;
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty() || trimmed.startsWith(";") || trimmed.startsWith("#")) continue;
            if (trimmed.startsWith("[")) {
                if (!trimmed.endsWith("]") || trimmed.length() <= 2) {
                    ok = false;
                    issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "INI 段标题格式错误，应为 [section]"));
                }
                continue;
            }
            if (trimmed.indexOf('=') <= 0 && trimmed.indexOf(':') <= 0) {
                ok = false;
                issues.add(issue("ERROR", "SYNTAX_ERROR", lineNo, "INI 行缺少 '=' 键值分隔符"));
            }
        }
        return ok;
    }

    private void validateHtml(String body, List<Map<String, Object>> issues) {
        String cleaned = Pattern.compile("(?s)<!--.*?-->").matcher(body)
                .replaceAll(mr -> "\n".repeat(countChar(mr.group(), '\n')));
        cleaned = Pattern.compile("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>").matcher(cleaned)
                .replaceAll(mr -> "\n".repeat(countChar(mr.group(), '\n')));
        cleaned = cleaned.replaceAll("(?is)<!DOCTYPE[^>]*>", "");
        Deque<String> stack = new ArrayDeque<>();
        Deque<Integer> lineStack = new ArrayDeque<>();
        Matcher matcher = PAT_HTML_TAG.matcher(cleaned);
        while (matcher.find()) {
            boolean isClosing = "/".equals(matcher.group(1));
            String tag = matcher.group(2).toLowerCase(Locale.ROOT);
            boolean selfClosing = "/".equals(matcher.group(3));
            if (HTML_VOID_TAGS.contains(tag)) continue;
            int lineNo = countChar(cleaned.substring(0, matcher.start()), '\n') + 1;
            if (isClosing) {
                if (stack.isEmpty()) {
                    issues.add(issue("WARN", "HTML_UNMATCHED_CLOSE", lineNo, "HTML 多余闭合标签 </" + tag + ">"));
                } else if (!stack.peek().equals(tag)) {
                    issues.add(issue("WARN", "HTML_TAG_MISMATCH", lineNo,
                            "HTML 标签不匹配：预期 </" + stack.peek() + ">，实际为 </" + tag + ">"));
                    if (stack.contains(tag)) {
                        while (!stack.isEmpty() && !stack.peek().equals(tag)) {
                            stack.pop();
                            lineStack.pop();
                        }
                        if (!stack.isEmpty()) {
                            stack.pop();
                            lineStack.pop();
                        }
                    }
                } else {
                    stack.pop();
                    lineStack.pop();
                }
            } else if (!selfClosing) {
                stack.push(tag);
                lineStack.push(lineNo);
            }
        }
        while (!stack.isEmpty()) {
            issues.add(issue("WARN", "HTML_UNCLOSED_TAG", lineStack.pop(), "HTML 标签 <" + stack.pop() + "> 可能未闭合"));
        }
    }

    private void flattenSectionedKv(String content, boolean isToml, Map<String, String> out) {
        String section = "";
        for (String raw : content.split("\\r?\\n")) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || (!isToml && trimmed.startsWith(";"))) continue;
            if (trimmed.startsWith("[")) {
                String stripped = stripInlineComment(trimmed).trim();
                if (isToml && stripped.startsWith("[[") && stripped.endsWith("]]")) {
                    section = stripped.substring(2, stripped.length() - 2).trim();
                } else if (stripped.endsWith("]")) {
                    section = stripped.substring(1, stripped.length() - 1).trim();
                }
                continue;
            }
            int sep = findUnquotedChar(trimmed, '=');
            if (sep <= 0 && !isToml) sep = findUnquotedChar(trimmed, ':');
            if (sep > 0) {
                String key = trimmed.substring(0, sep).trim();
                String val = stripInlineComment(trimmed.substring(sep + 1)).trim();
                if ((val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2)
                        || (val.startsWith("'") && val.endsWith("'") && val.length() >= 2)) {
                    val = val.substring(1, val.length() - 1);
                }
                String fullKey = section.isEmpty() ? key : (section + "." + key);
                out.put(fullKey, val);
            }
        }
    }

    private static String stripInlineComment(String s) {
        boolean inSingle = false, inDouble = false, escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (ch == '\\' && inDouble) { escaped = true; continue; }
            if (ch == '"' && !inSingle) inDouble = !inDouble;
            else if (ch == '\'' && !inDouble) inSingle = !inSingle;
            else if (ch == '#' && !inSingle && !inDouble) return s.substring(0, i);
        }
        return s;
    }

    private static int findUnquotedChar(String s, char target) {
        boolean inSingle = false, inDouble = false, escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (ch == '\\' && inDouble) { escaped = true; continue; }
            if (ch == '"' && !inSingle) inDouble = !inDouble;
            else if (ch == '\'' && !inDouble) inSingle = !inSingle;
            else if (ch == target && !inSingle && !inDouble) return i;
        }
        return -1;
    }

    private static boolean hasUnclosedQuote(String s) {
        boolean inSingle = false, inDouble = false, escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (ch == '\\' && inDouble) { escaped = true; continue; }
            if (ch == '"' && !inSingle) inDouble = !inDouble;
            else if (ch == '\'' && !inDouble) inSingle = !inSingle;
        }
        return inSingle || inDouble;
    }

    private static int countUnquotedBracketDelta(String s) {
        boolean inSingle = false, inDouble = false, escaped = false;
        int delta = 0;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (ch == '\\' && inDouble) { escaped = true; continue; }
            if (ch == '"' && !inSingle) inDouble = !inDouble;
            else if (ch == '\'' && !inDouble) inSingle = !inSingle;
            else if (!inSingle && !inDouble) {
                if (ch == '[') delta++;
                else if (ch == ']') delta--;
            }
        }
        return delta;
    }

    private static int countChar(String s, char target) {
        int cnt = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == target) cnt++;
        }
        return cnt;
    }

    private static int extractLineFromMessage(String msg) {
        if (msg == null) return 0;
        Matcher m = PAT_JSON_LINE.matcher(msg);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (NumberFormatException ignored) {}
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private void flattenObject(String prefix, Object obj, Map<String, String> out) {
        if (obj == null) {
            if (!prefix.isEmpty()) out.put(prefix, "null");
            return;
        }
        if (obj instanceof Map<?, ?> map) {
            for (var e : map.entrySet()) {
                String k = String.valueOf(e.getKey());
                String next = prefix.isEmpty() ? k : (prefix.endsWith(".") ? prefix + k : prefix + "." + k);
                flattenObject(next, e.getValue(), out);
            }
        } else if (obj instanceof List<?> list) {
            for (int i = 0; i < list.size(); i++) {
                flattenObject(prefix + "[" + i + "]", list.get(i), out);
            }
        } else {
            out.put(prefix, String.valueOf(obj));
        }
    }

    private static Map<String, Object> issue(String sev, String code, int line, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("severity", sev);
        m.put("code", code);
        m.put("line", line);
        m.put("message", msg);
        return m;
    }

    private static String shortMd5(String md5) {
        if (md5 == null) return "-";
        return md5.length() > 8 ? md5.substring(0, 8) : md5;
    }

    private static String normNs(String ns, String def) {
        return (ns == null || ns.isBlank()) ? def : ns.trim();
    }
}
