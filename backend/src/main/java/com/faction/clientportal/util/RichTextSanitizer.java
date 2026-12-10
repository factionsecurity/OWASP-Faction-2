package com.faction.clientportal.util;

import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

/**
 * Write-time sanitizer for rich text that reaches other users' browsers from a less trusted
 * author, such as an external App Owner's risk acceptance justification that the security team
 * reads. Keeps what the rich text editor produces (blocks, inline formatting, lists, tables, code,
 * links, images, classes and safe inline styles) and drops scripts, event handlers and
 * {@code javascript:} URLs.
 */
public final class RichTextSanitizer {

    private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
            .allowElements("p", "div", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6",
                    "ul", "ol", "li", "pre", "blockquote", "center",
                    "table", "thead", "tbody", "tfoot", "tr", "th", "td", "colgroup", "col",
                    "span", "b", "strong", "i", "em", "u", "s", "strike", "sub", "sup", "code", "mark",
                    "a", "img")
            .allowUrlProtocols("https", "http", "mailto")
            .allowAttributes("href", "title", "target").onElements("a")
            .requireRelNofollowOnLinks()
            .allowAttributes("src", "alt", "width", "height").onElements("img")
            .allowAttributes("colspan", "rowspan", "align", "valign", "width")
                    .onElements("table", "tr", "th", "td", "col")
            .allowAttributes("class").globally()
            .allowStyling()
            .toFactory();

    private RichTextSanitizer() {
    }

    private static final java.util.regex.Pattern IMAGE_WITH_SRC =
            java.util.regex.Pattern.compile("<img\\b[^>]*\\ssrc\\s*=", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern TAG = java.util.regex.Pattern.compile("<[^>]*>");
    private static final java.util.regex.Pattern BLANK_ENTITY =
            java.util.regex.Pattern.compile("&(nbsp|#160|#x0*a0);", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Sanitized HTML; null stays null. */
    public static String sanitize(String html) {
        return html == null ? null : POLICY.sanitize(html);
    }

    /**
     * Whether already-sanitized HTML shows anything: text other than whitespace once the tags are
     * stripped, or an image. {@code <p></p>} or what is left of {@code <script>x</script>} is not.
     */
    public static boolean hasVisibleContent(String sanitizedHtml) {
        if (sanitizedHtml == null || sanitizedHtml.isBlank()) {
            return false;
        }
        if (IMAGE_WITH_SRC.matcher(sanitizedHtml).find()) {
            return true;
        }
        String text = TAG.matcher(sanitizedHtml).replaceAll(" ");
        text = BLANK_ENTITY.matcher(text).replaceAll(" ").replace(' ', ' ');
        return !text.isBlank();
    }
}
