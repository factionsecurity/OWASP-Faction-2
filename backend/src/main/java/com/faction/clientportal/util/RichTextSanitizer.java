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

    /** Sanitized HTML; null stays null. */
    public static String sanitize(String html) {
        return html == null ? null : POLICY.sanitize(html);
    }
}
