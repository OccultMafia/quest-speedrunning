package speedrun.core.guide;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Flattens HTML into an ordered list of text blocks (headings, list items, paragraphs, table
 * rows). Not a full HTML parser: enough for guide pages, tolerant of sloppy markup.
 */
public final class Html {

    /** One block of text with the tag that opened it. */
    public static final class Block {
        /** "h1".."h6", "li", "p", "tr", "dt", "dd", "div". */
        public final String tag;
        public final String text;
        /** Attributes of the opening tag (data-* attributes carry route directives). */
        public final Map<String, String> attrs;
        /** List nesting depth for "li" (1 = top level). */
        public final int depth;

        Block(String tag, String text, Map<String, String> attrs, int depth) {
            this.tag = tag;
            this.text = text;
            this.attrs = attrs;
            this.depth = depth;
        }

        public int headingLevel() {
            return tag.length() == 2 && tag.charAt(0) == 'h' && Character.isDigit(tag.charAt(1)) ? tag.charAt(1) - '0' : 0;
        }

        @Override
        public String toString() {
            return tag + ": " + text;
        }
    }

    public static final class Document {
        public String title;
        public final List<Block> blocks = new ArrayList<>();
    }

    private static final Pattern TAG = Pattern.compile("<(/?)([a-zA-Z][a-zA-Z0-9]*)([^>]*)>");
    private static final Pattern ATTR = Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*(?:=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s>]+)))?");
    private static final String BLOCK_TAGS = "|h1|h2|h3|h4|h5|h6|li|p|tr|dt|dd|div|section|article|ol|ul|table|br|blockquote|pre|";
    private static final String TEXT_BLOCKS = "|h1|h2|h3|h4|h5|h6|li|p|tr|dt|dd|div|blockquote|pre|";

    private Html() {
    }

    public static Document parse(String html) {
        Document doc = new Document();
        String s = html
                .replaceAll("(?s)<!--.*?-->", " ")
                .replaceAll("(?s)<![^>]*>|<\\?[^>]*>", " ")
                .replaceAll("(?is)<script\\b.*?</script>", " ")
                .replaceAll("(?is)<style\\b.*?</style>", " ")
                .replaceAll("(?is)<noscript\\b.*?</noscript>", " ");
        s = wikiClean(s);
        Matcher tm = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(s);
        if (tm.find()) doc.title = clean(decode(tm.group(1).replaceAll("<[^>]+>", " ")));

        StringBuilder buf = new StringBuilder();
        String curTag = null;
        Map<String, String> curAttrs = new LinkedHashMap<>();
        int listDepth = 0;
        int curDepth = 0;
        boolean inTitle = false;
        boolean inCell = false;

        Matcher m = TAG.matcher(s);
        int last = 0;
        while (m.find()) {
            if (!inTitle) buf.append(s, last, m.start());
            last = m.end();
            boolean close = !m.group(1).isEmpty();
            String tag = m.group(2).toLowerCase(Locale.ROOT);
            if (tag.equals("title")) {
                inTitle = !close;
                continue;
            }
            if (tag.equals("td") || tag.equals("th")) {
                if (!close && inCell) buf.append(" | ");
                inCell = true;
                continue;
            }
            if (!BLOCK_TAGS.contains("|" + tag + "|")) {
                continue; // inline tag: keep its text
            }
            if (tag.equals("br")) {
                buf.append(' ');
                continue;
            }
            // A block boundary: flush what we have.
            flush(doc, curTag, buf, curAttrs, curDepth);
            buf.setLength(0);
            if (tag.equals("ol") || tag.equals("ul")) {
                listDepth = Math.max(0, listDepth + (close ? -1 : 1));
                curTag = null;
                continue;
            }
            if (tag.equals("tr")) inCell = false;
            if (close) {
                curTag = null;
                curAttrs = new LinkedHashMap<>();
            } else if (TEXT_BLOCKS.contains("|" + tag + "|")) {
                curTag = tag;
                curAttrs = attrs(m.group(3));
                curDepth = tag.equals("li") ? Math.max(1, listDepth) : 0;
            } else {
                curTag = null;
            }
        }
        if (last < s.length()) buf.append(s.substring(last));
        flush(doc, curTag, buf, curAttrs, curDepth);
        return doc;
    }

    private static final Pattern CHAT_OPTIONS = Pattern.compile("(?is)<span class=\"chat-options\">(.*?)\\)</span>");
    private static final Pattern CHAT_TITLE = Pattern.compile("(?is)class=\"chat-options-underline\"[^>]*title=\"([^\"]*)\"");

    /**
     * OSRS Wiki markup: drops hidden tooltips and edit links, and turns chat-option widgets
     * ("(1•2)" with the option texts in title attributes) into an [[options ...]] directive.
     */
    static String wikiClean(String s) {
        if (!s.contains("mw-") && !s.contains("chat-options")) return s;
        s = s.replaceAll("(?is)<div class=\"hidden js-tooltip-wrapper[^>]*>.*?</table>\\s*</div>\\s*</div>", " ");
        s = s.replaceAll("(?is)<span class=\"hidden js-tooltip-click\"[^>]*>.*?</span>", " ");
        s = s.replaceAll("(?is)<span class=\"mw-editsection\">.*?\\]</span>\\s*</span>", " ");
        Matcher m = CHAT_OPTIONS.matcher(s);
        StringBuffer b = new StringBuffer();
        while (m.find()) {
            List<String> titles = new ArrayList<>();
            Matcher t = CHAT_TITLE.matcher(m.group(1));
            while (t.find()) {
                titles.add(t.group(1).replace("&quot;", "'").replace("\"", "'").replace("|", "/").replace("]", ")"));
            }
            String repl = titles.isEmpty() ? " " : " [[options options=\"" + String.join("|", titles) + "\"]] ";
            m.appendReplacement(b, Matcher.quoteReplacement(repl));
        }
        m.appendTail(b);
        return b.toString();
    }

    private static void flush(Document doc, String tag, StringBuilder buf, Map<String, String> attrs, int depth) {
        String text = clean(decode(buf.toString()));
        String directive = attrs.get("data-route");
        if (directive != null && !directive.isEmpty()) {
            text = (text + " " + decode(directive)).trim();
        }
        if (text.isEmpty() || text.equals("|")) return;
        doc.blocks.add(new Block(tag == null ? "p" : tag, text, attrs, depth));
    }

    static Map<String, String> attrs(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher a = ATTR.matcher(raw == null ? "" : raw);
        while (a.find()) {
            String v = a.group(3) != null ? a.group(3) : a.group(4) != null ? a.group(4) : a.group(5);
            out.put(a.group(1).toLowerCase(Locale.ROOT), v == null ? "" : v);
        }
        return out;
    }

    public static String clean(String s) {
        return s.replace('\u00a0', ' ').replaceAll("\\s+", " ").replaceAll("^[\\s|]+|[\\s|]+$", "").trim();
    }

    public static String decode(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder b = new StringBuilder();
        Matcher m = Pattern.compile("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").matcher(s);
        int last = 0;
        while (m.find()) {
            b.append(s, last, m.start());
            String e = m.group(1);
            String r;
            if (e.startsWith("#x") || e.startsWith("#X")) {
                r = String.valueOf((char) Integer.parseInt(e.substring(2), 16));
            } else if (e.startsWith("#")) {
                r = String.valueOf((char) Integer.parseInt(e.substring(1)));
            } else {
                switch (e) {
                    case "amp": r = "&"; break;
                    case "lt": r = "<"; break;
                    case "gt": r = ">"; break;
                    case "quot": r = "\""; break;
                    case "apos": r = "'"; break;
                    case "nbsp": r = " "; break;
                    case "rsquo": case "lsquo": r = "'"; break;
                    case "rdquo": case "ldquo": r = "\""; break;
                    case "ndash": r = "-"; break;
                    case "mdash": r = "-"; break;
                    case "rarr": r = "->"; break;
                    case "times": r = "x"; break;
                    case "hellip": r = "..."; break;
                    default: r = m.group(0);
                }
            }
            b.append(r);
            last = m.end();
        }
        b.append(s.substring(last));
        return b.toString();
    }
}
