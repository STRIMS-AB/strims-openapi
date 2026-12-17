package dev.strims.openapi.processor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;

/**
 * Turns doc comments into OpenAPI text. Only standard Javadoc is used: the first sentence becomes the summary,
 * {@code @param}, {@code @return}, {@code @throws} and {@code @deprecated} describe the rest. HTML is converted to
 * Markdown; Markdown doc comments ({@code ///}, JDK 23+) are used as they are.
 */
final class Javadoc {

    record Throws(String type, String text) {
    }

    /** A parsed doc comment. All text is Markdown; absent parts are null. */
    record Doc(String text, String summary, String body, Map<String, String> params, String returns,
               List<Throws> throwsTags, String deprecated) {

        static final Doc EMPTY = new Doc(null, null, null, Map.of(), null, List.of(), null);

        boolean isEmpty() {
            return text == null && params.isEmpty() && returns == null && throwsTags.isEmpty() && deprecated == null;
        }
    }

    private static final Pattern PRE = Pattern.compile("(?is)<pre[^>]*>(.*?)</pre\\s*>");
    private static final Pattern LINK = Pattern.compile("(?is)<a\\s[^>]*href\\s*=\\s*[\"']([^\"']*)[\"'][^>]*>(.*?)</a\\s*>");
    private static final Pattern TAG = Pattern.compile("(?i)</?\\s*([a-z][a-z0-9]*)(\\s[^<>]*)?/?>");
    private static final Set<String> HTML_TAGS = Set.of(
            "p", "br", "b", "i", "em", "strong", "code", "tt", "pre", "ul", "ol", "li", "a", "h1", "h2", "h3", "h4",
            "h5", "h6", "div", "span", "blockquote", "table", "tr", "td", "th", "thead", "tbody", "tfoot", "sup",
            "sub", "small", "big", "u", "s", "strike", "dl", "dt", "dd", "hr", "img", "caption", "cite", "font",
            "center", "abbr", "wbr", "var", "kbd", "samp", "section", "article", "header", "footer", "nav", "mark");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);");
    private static final String CODE_MARK = "\u0000code";

    private final Elements elements;
    private final Method docCommentKind;

    Javadoc(Elements elements) {
        this.elements = elements;
        Method method;
        try {
            method = Elements.class.getMethod("getDocCommentKind", Element.class);
        } catch (NoSuchMethodException e) {
            method = null;
        }
        this.docCommentKind = method;
    }

    Doc of(Element element) {
        if (element == null) {
            return Doc.EMPTY;
        }
        String raw;
        try {
            raw = elements.getDocComment(element);
        } catch (RuntimeException e) {
            return Doc.EMPTY;
        }
        if (raw == null || raw.isBlank()) {
            return Doc.EMPTY;
        }
        return parse(raw, isMarkdown(element));
    }

    private boolean isMarkdown(Element element) {
        if (docCommentKind == null) {
            return false;
        }
        try {
            Object kind = docCommentKind.invoke(elements, element);
            return kind != null && kind.toString().equals("END_OF_LINE");
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;
        }
    }

    static Doc parse(String raw, boolean markdown) {
        StringBuilder main = new StringBuilder();
        List<String[]> tags = new ArrayList<>();
        StringBuilder current = main;
        String tag = null;
        boolean code = false;
        for (String line : lines(raw, markdown)) {
            String trimmed = line.strip();
            if (!code && trimmed.length() > 1 && trimmed.charAt(0) == '@' && Character.isLetter(trimmed.charAt(1))) {
                if (tag != null) {
                    tags.add(new String[] {tag, current.toString()});
                }
                int space = indexOfWhitespace(trimmed);
                tag = trimmed.substring(1, space < 0 ? trimmed.length() : space);
                current = new StringBuilder(space < 0 ? "" : trimmed.substring(space + 1));
            } else {
                current.append('\n').append(line);
            }
            if (markdown) {
                if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                    code = !code;
                }
            } else {
                int opens = count(trimmed, "<pre");
                int closes = count(trimmed, "</pre");
                if (opens > closes) {
                    code = true;
                } else if (closes > opens) {
                    code = false;
                }
            }
        }
        if (tag != null) {
            tags.add(new String[] {tag, current.toString()});
        }

        Map<String, String> params = new LinkedHashMap<>();
        String returns = null;
        String deprecated = null;
        List<Throws> throwsTags = new ArrayList<>();
        for (String[] t : tags) {
            String body = t[1].strip();
            switch (t[0]) {
                case "param" -> {
                    String[] parts = firstWord(body);
                    if (!parts[0].startsWith("<")) {
                        params.put(parts[0], convert(parts[1], markdown));
                    }
                }
                case "return" -> returns = convert(body, markdown);
                case "throws", "exception" -> {
                    String[] parts = firstWord(body);
                    throwsTags.add(new Throws(parts[0], convert(parts[1], markdown)));
                }
                case "deprecated" -> deprecated = convert(body, markdown);
                default -> {
                }
            }
        }
        params.values().removeIf(v -> v == null);

        String rawMain = main.toString();
        String text = convert(rawMain, markdown);
        String summary;
        String body;
        String explicitSummary = summaryTag(rawMain);
        if (explicitSummary != null) {
            summary = trimPeriod(convert(explicitSummary, markdown));
            String plain = text == null ? "" : text;
            String converted = convert(explicitSummary, markdown);
            body = converted != null && plain.startsWith(converted) ? emptyToNull(plain.substring(converted.length()).strip()) : null;
        } else {
            String[] split = split(text);
            summary = split[0];
            body = split[1];
        }
        return new Doc(text, summary, body, params, returns, throwsTags, deprecated);
    }

    /** Splits text into its first sentence (without the final period) and the rest. */
    static String[] split(String text) {
        if (text == null) {
            return new String[] {null, null};
        }
        if (text.startsWith("```") || text.startsWith("- ")) {
            return new String[] {null, text};
        }
        int paragraphEnd = text.indexOf("\n\n");
        String first = paragraphEnd < 0 ? text : text.substring(0, paragraphEnd);
        int end = first.length();
        for (int i = 0; i < first.length() - 1; i++) {
            if (first.charAt(i) == '.' && Character.isWhitespace(first.charAt(i + 1))) {
                end = i + 1;
                break;
            }
        }
        String summary = trimPeriod(first.substring(0, end).replace('\n', ' ').strip());
        String body = text.substring(end).strip();
        return new String[] {emptyToNull(summary), emptyToNull(body)};
    }

    private static String trimPeriod(String s) {
        if (s != null && s.endsWith(".") && !s.endsWith("..")) {
            return s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String convert(String s, boolean markdown) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return emptyToNull(markdown ? paragraphs(inlineTags(s, false, false)) : htmlToMarkdown(s));
    }

    private static List<String> lines(String raw, boolean markdown) {
        List<String> lines = new ArrayList<>(List.of(raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)));
        if (!markdown && decorated(lines)) {
            for (int i = 0; i < lines.size(); i++) {
                String stripped = lines.get(i).stripLeading();
                lines.set(i, stripped.startsWith("*") ? stripped.substring(1) : stripped);
            }
        }
        int indent = Integer.MAX_VALUE;
        for (String line : lines) {
            if (!line.isBlank()) {
                indent = Math.min(indent, line.length() - line.stripLeading().length());
            }
        }
        List<String> result = new ArrayList<>();
        for (String line : lines) {
            result.add(line.isBlank() ? "" : line.substring(Math.min(indent, line.length())));
        }
        return result;
    }

    /** True when every non-blank line still starts with the {@code *} decoration (some compilers keep it). */
    private static boolean decorated(List<String> lines) {
        boolean any = false;
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            if (!line.stripLeading().startsWith("*")) {
                return false;
            }
            any = true;
        }
        return any;
    }

    static String htmlToMarkdown(String s) {
        List<String> blocks = new ArrayList<>();
        StringBuilder out = new StringBuilder();
        Matcher pre = PRE.matcher(s);
        int last = 0;
        while (pre.find()) {
            out.append(s, last, pre.start());
            String code = inlineTags(pre.group(1), true, true);
            code = code.replaceAll("(?i)</?\\s*code\\s*>", "");
            code = decodeEntities(code).replaceAll("^\\n+|\\n+$", "");
            blocks.add(code.stripTrailing());
            out.append("\n\n").append(CODE_MARK).append(blocks.size() - 1).append("\n\n");
            last = pre.end();
        }
        out.append(s.substring(last));

        // Whitespace before a list item is source formatting: the item starts its own line anyway.
        String text = inlineTags(out.toString(), false, true).replaceAll("(?i)\\s+(?=<(li|dt|dd)[\\s>])", "");
        Matcher link = LINK.matcher(text);
        text = link.replaceAll(m -> Matcher.quoteReplacement("[" + m.group(2).strip() + "](" + m.group(1) + ")"));
        Matcher tag = TAG.matcher(text);
        StringBuilder converted = new StringBuilder();
        while (tag.find()) {
            String name = tag.group(1).toLowerCase(java.util.Locale.ROOT);
            boolean closing = tag.group().startsWith("</");
            String replacement;
            if (!HTML_TAGS.contains(name)) {
                replacement = tag.group();
            } else {
                replacement = switch (name) {
                    case "p", "div", "blockquote", "table", "dl", "section", "article" -> "\n\n";
                    case "h1", "h2", "h3", "h4", "h5", "h6" -> closing ? "**\n\n" : "\n\n**";
                    case "br", "tr", "hr" -> "\n";
                    case "b", "strong" -> "**";
                    case "i", "em", "cite", "var" -> "*";
                    case "code", "tt", "kbd", "samp" -> "`";
                    case "ul", "ol" -> "\n\n";
                    case "li", "dt" -> closing ? "" : "\n- ";
                    case "dd" -> closing ? "" : ": ";
                    case "td", "th" -> closing ? " " : "";
                    default -> "";
                };
            }
            tag.appendReplacement(converted, Matcher.quoteReplacement(replacement));
        }
        tag.appendTail(converted);
        text = paragraphs(decodeEntities(converted.toString()));
        for (int i = 0; i < blocks.size(); i++) {
            text = text.replace(CODE_MARK + i, "```\n" + blocks.get(i) + "\n```");
        }
        return text.strip();
    }

    /** Joins hard-wrapped lines into paragraphs; keeps list items and fenced code blocks on their own lines. */
    static String paragraphs(String text) {
        StringBuilder out = new StringBuilder();
        StringBuilder paragraph = new StringBuilder();
        boolean fence = false;
        for (String line : text.split("\n", -1)) {
            String trimmed = line.strip();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flush(out, paragraph);
                out.append(line.stripTrailing()).append('\n');
                fence = !fence;
                continue;
            }
            if (fence) {
                out.append(line).append('\n');
                continue;
            }
            if (trimmed.isEmpty()) {
                flush(out, paragraph);
                if (out.length() > 0 && !out.toString().endsWith("\n\n")) {
                    out.append('\n');
                }
                continue;
            }
            boolean item = trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.matches("\\d+[.)] .*")
                    || trimmed.startsWith(CODE_MARK);
            if (item) {
                flush(out, paragraph);
                paragraph.append(trimmed);
            } else {
                if (paragraph.length() > 0) {
                    paragraph.append(' ');
                }
                paragraph.append(trimmed);
            }
        }
        flush(out, paragraph);
        return out.toString().replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static void flush(StringBuilder out, StringBuilder paragraph) {
        if (paragraph.length() > 0) {
            out.append(paragraph.toString().replaceAll(" {2,}", " ")).append('\n');
            paragraph.setLength(0);
        }
    }

    /**
     * Renders {@code {@code x}}, {@code {@link X#y}} and friends. With {@code raw}, code is left unformatted (inside
     * code blocks). With {@code html}, the text of {@code @code} and {@code @literal} is entity-escaped so the HTML
     * conversion that follows leaves it alone.
     */
    private static String inlineTags(String s, boolean raw, boolean html) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            int start = s.indexOf("{@", i);
            if (start < 0) {
                out.append(s, i, s.length());
                break;
            }
            out.append(s, i, start);
            int end = closingBrace(s, start);
            if (end < 0) {
                out.append(s.substring(start));
                break;
            }
            String inner = s.substring(start + 2, end);
            int split = indexOfWhitespace(inner);
            String name = split < 0 ? inner : inner.substring(0, split);
            String arg = split < 0 ? "" : inner.substring(split + 1).strip();
            if (html && (name.equals("code") || name.equals("literal"))) {
                arg = arg.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            }
            out.append(render(name, arg, raw));
            i = end + 1;
        }
        return out.toString();
    }

    private static String render(String tag, String arg, boolean raw) {
        return switch (tag) {
            case "code" -> raw ? arg : code(arg);
            case "literal", "summary" -> arg;
            case "link", "linkplain" -> {
                String[] parts = reference(arg);
                if (parts[1] != null) {
                    yield parts[1];
                }
                yield tag.equals("link") && !raw ? code(parts[0]) : parts[0];
            }
            case "value" -> arg.isEmpty() ? "" : (raw ? reference(arg)[0] : code(reference(arg)[0]));
            case "index" -> firstWord(arg)[0].replace("\"", "");
            case "inheritDoc", "docRoot" -> "";
            default -> arg;
        };
    }

    /** Splits a link argument into the readable reference ({@code Type.member}) and an optional label. */
    private static String[] reference(String arg) {
        int depth = 0;
        int end = arg.length();
        for (int i = 0; i < arg.length(); i++) {
            char c = arg.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (Character.isWhitespace(c) && depth == 0) {
                end = i;
                break;
            }
        }
        String ref = arg.substring(0, end).replaceAll("\\(.*\\)", "");
        if (ref.startsWith("#")) {
            ref = ref.substring(1);
        }
        ref = ref.replace('#', '.');
        String label = arg.substring(end).strip();
        return new String[] {ref, label.isEmpty() ? null : label};
    }

    private static String code(String s) {
        return s.contains("`") ? "`` " + s + " ``" : "`" + s + "`";
    }

    private static String summaryTag(String raw) {
        int start = raw.indexOf("{@summary");
        if (start < 0) {
            return null;
        }
        int end = closingBrace(raw, start);
        return end < 0 ? null : raw.substring(start + "{@summary".length(), end).strip();
    }

    private static int closingBrace(String s, int start) {
        int depth = 0;
        for (int j = start; j < s.length(); j++) {
            char c = s.charAt(j);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return j;
                }
            }
        }
        return -1;
    }

    static String decodeEntities(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String entity = m.group(1);
            String replacement;
            try {
                if (entity.startsWith("#x")) {
                    replacement = new String(Character.toChars(Integer.parseInt(entity.substring(2), 16)));
                } else if (entity.startsWith("#")) {
                    replacement = new String(Character.toChars(Integer.parseInt(entity.substring(1))));
                } else {
                    replacement = switch (entity) {
                        case "lt" -> "<";
                        case "gt" -> ">";
                        case "amp" -> "&";
                        case "quot" -> "\"";
                        case "apos" -> "'";
                        case "nbsp" -> " ";
                        case "mdash" -> "\u2014";
                        case "ndash" -> "\u2013";
                        case "hellip" -> "\u2026";
                        case "copy" -> "\u00a9";
                        default -> m.group();
                    };
                }
            } catch (IllegalArgumentException e) {
                replacement = m.group();
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String[] firstWord(String s) {
        String stripped = s.strip();
        int space = indexOfWhitespace(stripped);
        if (space < 0) {
            return new String[] {stripped, ""};
        }
        return new String[] {stripped.substring(0, space), stripped.substring(space + 1).strip()};
    }

    private static int indexOfWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static int count(String s, String part) {
        int n = 0;
        int index = s.toLowerCase(java.util.Locale.ROOT).indexOf(part);
        while (index >= 0) {
            n++;
            index = s.toLowerCase(java.util.Locale.ROOT).indexOf(part, index + part.length());
        }
        return n;
    }

    private static String emptyToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
