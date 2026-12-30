package com.faction.clientportal.util.reporting;

import org.docx4j.XmlUtils;
import org.docx4j.openpackaging.packages.WordprocessingMLPackage;
import org.docx4j.openpackaging.parts.WordprocessingML.MainDocumentPart;
import org.docx4j.wml.Body;
import org.docx4j.wml.SectPr;
import org.docx4j.wml.Tbl;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table imported from a rich-text field is clamped to the <em>body</em> section's writable
 * width, even when the report template opens with a full-bleed cover section.
 *
 * <p>docx4j sizes an imported HTML table against its own viewport rather than the page, so a
 * table with long cells comes back far wider than the text column. {@code clampToPageWidth}
 * scales it back, but it used to measure the budget against {@code getSections().get(0)}. When
 * the first section is a full-bleed cover (zero margins) that budget became the whole page, so a
 * table that overflowed the bodied section but fit the cover's width was left unclamped and ran
 * off the right margin. The clamp now measures the narrowest section instead.
 */
class DocxUtilsTableClampTest {

    private static final String W =
            "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"";

    private static final int LETTER_W = 12240;
    private static final int BODY_MARGIN = 1440;                        // 1 inch
    private static final int BODY_WRITABLE = LETTER_W - 2 * BODY_MARGIN; // 9360
    private static final int GUTTER = 120;                              // TABLE_RIGHT_GUTTER_TWIPS

    /** Three columns of long, mostly-unbreakable text — the importer sizes this far wider than the
     *  body text column (the real-world case is SHA-1 hashes, installer names and repo URLs). */
    private static final String WIDE_TABLE =
            "<table><tbody>"
          + "<tr><td>1</td><td>Example Windows Application</td>"
          + "<td>Installer SHA1 Hash: "
          + "XXXX2042a854a0590d63ce7f844a5c3b32d4XXXX2042a854a0590d63ce7f844a5c3b32d4XXXX</td></tr>"
          + "<tr><td>2</td><td>Source Code</td>"
          + "<td>Repository URL: "
          + "https://github.com/example-organization/a-fairly-long-repository-name-goes-here</td></tr>"
          + "</tbody></table>";

    /** A package whose first section is a full-bleed cover (zero margins) and whose body section
     *  uses 1-inch margins — the layout that exposed the overflow. */
    private static WordprocessingMLPackage coverThenBodyPackage() throws Exception {
        WordprocessingMLPackage pkg = WordprocessingMLPackage.createPackage();
        MainDocumentPart main = pkg.getMainDocumentPart();

        // section 0: a paragraph carrying a full-bleed (zero-margin) section break
        main.addObject(XmlUtils.unmarshalString(
                "<w:p " + W + "><w:pPr><w:sectPr>"
              + "<w:pgSz w:w=\"" + LETTER_W + "\" w:h=\"15840\"/>"
              + "<w:pgMar w:top=\"0\" w:right=\"0\" w:bottom=\"0\" w:left=\"0\""
              + " w:header=\"0\" w:footer=\"0\" w:gutter=\"0\"/>"
              + "</w:sectPr></w:pPr></w:p>"));

        // section 1 (body): the trailing body-level sectPr, 1-inch margins
        Body body = main.getJaxbElement().getBody();
        body.setSectPr((SectPr) XmlUtils.unmarshalString(
                "<w:sectPr " + W + ">"
              + "<w:pgSz w:w=\"" + LETTER_W + "\" w:h=\"15840\"/>"
              + "<w:pgMar w:top=\"" + BODY_MARGIN + "\" w:right=\"" + BODY_MARGIN + "\""
              + " w:bottom=\"" + BODY_MARGIN + "\" w:left=\"" + BODY_MARGIN + "\""
              + " w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>"));
        return pkg;
    }

    @SuppressWarnings("unchecked")
    private static String convert(WordprocessingMLPackage pkg, String html) throws Exception {
        DocxUtils utils = new DocxUtils(pkg, ReportData.builder().build());
        Method wrapHTML = DocxUtils.class.getDeclaredMethod(
                "wrapHTML", String.class, String.class, String.class);
        wrapHTML.setAccessible(true);
        List<Object> converted = (List<Object>) wrapHTML.invoke(utils, html, "", "");
        return converted.stream().map(XmlUtils::marshaltoString).reduce("", String::concat);
    }

    /** A width attribute as a number. A value that does not fit an int fails the test with a
     *  message, where a bare {@link NumberFormatException} would report as an error without one. */
    private static int twips(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            throw new AssertionError("not a width in twips: " + digits, e);
        }
    }

    private static int gridWidth(String xml) {
        int sum = 0;
        Matcher m = Pattern.compile("<w:gridCol w:w=\"(\\d+)\"").matcher(xml);
        while (m.find()) sum += twips(m.group(1));
        return sum;
    }

    /** The largest dxa {@code <w:tblW>} declared on any table, or 0 if none. */
    private static int maxDeclaredTableWidth(String xml) {
        int max = 0;
        Matcher m = Pattern.compile("<w:tblW w:w=\"(\\d+)\" w:type=\"dxa\"").matcher(xml);
        while (m.find()) max = Math.max(max, twips(m.group(1)));
        return max;
    }

    @Test
    void clampsAnImportedTableToTheBodyWidthDespiteAFullBleedCover() throws Exception {
        String xml = convert(coverThenBodyPackage(), WIDE_TABLE);

        assertThat(xml).contains("<w:gridCol");                    // a table was imported
        assertThat(gridWidth(xml))
                .as("imported table grid must fit the body text column, not the full-bleed cover page")
                .isLessThanOrEqualTo(BODY_WRITABLE - GUTTER);       // 9240 twips
        assertThat(maxDeclaredTableWidth(xml))
                .as("declared <w:tblW> must be clamped too, or Word reserves the original width")
                .isLessThanOrEqualTo(BODY_WRITABLE - GUTTER);       // 9240 twips
    }

    /** Runs the clamp directly on a table built from XML, for cases the HTML importer does not produce. */
    private static String clamp(WordprocessingMLPackage pkg, String tblXml) throws Exception {
        DocxUtils utils = new DocxUtils(pkg, ReportData.builder().build());
        Method clamp = DocxUtils.class.getDeclaredMethod("clampToPageWidth", Tbl.class);
        clamp.setAccessible(true);
        Tbl tbl = (Tbl) XmlUtils.unwrap(XmlUtils.unmarshalString(tblXml));
        clamp.invoke(utils, tbl);
        return XmlUtils.marshaltoString(tbl);
    }

    private static String wideTable(String tblW) {
        return "<w:tbl " + W + "><w:tblPr>" + tblW + "</w:tblPr>"
             + "<w:tblGrid><w:gridCol w:w=\"800\"/><w:gridCol w:w=\"6000\"/><w:gridCol w:w=\"6000\"/></w:tblGrid>"
             + "<w:tr><w:tc><w:p/></w:tc><w:tc><w:p/></w:tc><w:tc><w:p/></w:tc></w:tr></w:tbl>";
    }

    /** A percentage width is relative to the page already; writing twips into it would be wrong. */
    @Test
    void leavesAPercentageTableWidthAlone() throws Exception {
        String xml = clamp(coverThenBodyPackage(), wideTable("<w:tblW w:w=\"5000\" w:type=\"pct\"/>"));

        assertThat(gridWidth(xml)).isLessThanOrEqualTo(BODY_WRITABLE - GUTTER);
        assertThat(xml).contains("<w:tblW w:w=\"5000\" w:type=\"pct\"/>");
    }

    /** The overhang comes off the widest columns, so a narrow column keeps its measured width. */
    @Test
    void takesTheOverhangFromTheWidestColumns() throws Exception {
        String xml = clamp(coverThenBodyPackage(), wideTable("<w:tblW w:w=\"12800\" w:type=\"dxa\"/>"));

        assertThat(xml).contains("<w:gridCol w:w=\"800\"/>");
        assertThat(gridWidth(xml)).isEqualTo(BODY_WRITABLE - GUTTER);
        assertThat(maxDeclaredTableWidth(xml)).isEqualTo(BODY_WRITABLE - GUTTER);
    }
}
