package com.ax.sqltoy;

import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.awt.datatransfer.DataFlavor;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 用项目内的 Java / XML 文件验证控制台以外的编辑器功能。 */
public class SqlToyEditorRegressionTest extends BasePlatformTestCase {

    public void testJavaReferenceAndReverseNavigationAcrossDialects() {
        myFixture.addFileToProject("queries.sql.xml", """
                <sqltoy>
                    <sql id="order_list">select 1</sql>
                    <sql id="postgresql_order_list">select 2</sql>
                    <sql id="gaussdb_order_list">select 3</sql>
                    <sql id="vastbase_order_list">select 4</sql>
                </sqltoy>
                """);
        var file = myFixture.configureByText("OrderDao.java",
                "class OrderDao { void query() { find(\"ord<caret>er_list\"); } }");
        var reference = literalReference();
        var targets = Arrays.stream(reference.multiResolve(false))
                .map(result -> result.getElement().getText().replace("\"", ""))
                .collect(Collectors.toSet());
        assertEquals(Set.of("order_list", "postgresql_order_list", "gaussdb_order_list", "vastbase_order_list"), targets);
        var usage = assertOneElement(SqlToyJavaSqlIdResolver.findDialectLiteralTargets(getProject(), "gaussdb_order_list"));
        assertEquals(file, usage.getContainingFile());
        assertEquals("\"order_list\"", usage.getText());
    }

    public void testEmptyDaoArgumentOffersCompletionAndChooser() {
        myFixture.addFileToProject("list.sql.xml", "<sqltoy><sql id=\"list_all\">select 1</sql></sqltoy>");
        myFixture.configureByText("ListDao.java", "class ListDao { void query() { findByMap(\"<caret>\"); } }");
        var reference = literalReference();
        assertTrue(Arrays.stream(reference.getVariants())
                .anyMatch(value -> value instanceof LookupElement item && "list_all".equals(item.getLookupString())));
        assertTrue(new SqlToyChooseSqlIdIntention().isAvailable(getProject(), myFixture.getEditor(), reference.getElement()));
    }

    public void testConstantArgumentResolvesId() {
        var file = myFixture.configureByText("ConstantDao.java", """
                class ConstantDao {
                    static final String QUERY = "list_recent";
                    void query() { findOne(QU<caret>ERY); }
                }
                """);
        var expression = SqlToyJavaSqlIdResolver.getSqlIdConstantArgument(
                file.findElementAt(myFixture.getEditor().getCaretModel().getOffset()));
        assertNotNull(expression);
        assertEquals("list_recent", SqlToyJavaSqlIdResolver.getSqlIdFromConstantArgument(expression));
    }

    public void testIncludeReferenceAndReverseLookup() {
        var common = myFixture.addFileToProject("common.sql.xml",
                "<sqltoy><sql id=\"shared_fields\">id, name</sql></sqltoy>");
        var file = myFixture.configureByText("main.sql.xml",
                "<sqltoy><sql id=\"list_all\">select @include(\"shared_<caret>fields\") from orders</sql></sqltoy>");
        var reference = file.findReferenceAt(myFixture.getEditor().getCaretModel().getOffset());
        assertNotNull(reference);
        assertNotNull(reference.resolve());
        assertEquals(common, reference.resolve().getContainingFile());
        var usages = new SqlToySqlIncludeResolver().findIncludeTargets(getProject(), "shared_fields");
        assertEquals(file, assertOneElement(usages).getContainingFile());
    }

    public void testMapKitParameterOrderAndCacheAliases() {
        myFixture.addFileToProject("staff.sql.xml", """
                <sqltoy><sql id="staff_list">
                    <value><![CDATA[SELECT * FROM staff WHERE id IN (:staffIds) AND org=:org AND parent=:org]]></value>
                    <cache-arg param="staffName" alias-name="staffIds"/>
                </sql></sqltoy>
                """);
        myFixture.configureByText("StaffDao.java",
                "class StaffDao { void query() { find(\"staff_<caret>list\"); } }");
        var target = assertOneElement(SqlToySqlIdXmlResolver.findTargets(getProject(), "staff_list"));
        var tag = SqlToySqlIdXmlResolver.getSqlTag(target);
        assertNotNull(tag);
        var aliases = SqlToySqlIdXmlResolver.collectCacheArgAliases(tag);
        assertEquals(List.of("staffName", "org"),
                SqlToySqlParameterExtractor.extractMapKitParameterNames(target.sqlText(), aliases));
        var literal = literalReference().getElement();
        assertTrue(new SqlToyGenerateMapKitIntention().isAvailable(getProject(), myFixture.getEditor(), literal));
        assertFalse(SqlToyGenerateMapKitIntention.canGenerate(literal, "SELECT 1"));
    }

    public void testTooltipHighlightAndOriginalSqlCopy() {
        String sql = "SELECT id FROM orders WHERE amount < :max";
        myFixture.addFileToProject("preview.sql.xml",
                "<sqltoy><sql id=\"order_preview\"><![CDATA[" + sql + "]]></sql></sqltoy>");
        myFixture.configureByText("Preview.java", "class Preview { String sqlId = \"order_preview\"; }");
        String html = SqlToySqlHtmlHighlighter.toHtml(sql);
        assertTrue(html.contains("<span"));
        assertTrue(html.contains("&lt;"));
        assertTrue(html.contains(":max"));
        assertTrue(new SqlToyCopySqlTooltipLinkHandler().handleLink("order_preview", myFixture.getEditor()));
        assertEquals(sql, CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
    }

    public void testDuplicateSqlIdAndMissingReferences() {
        myFixture.enableInspections(new SqlToyUnresolvedSqlIdInspection(), new SqlToyUnresolvedIncludeInspection());
        XmlFile xml = (XmlFile) myFixture.configureByText("duplicate.sql.xml", """
                <sqltoy>
                    <sql id="known_query">SELECT 1</sql>
                    <sql id="KNOWN_QUERY">SELECT 2</sql>
                    <sql id="outer_query">@include("missing_include")</sql>
                </sqltoy>
                """);
        assertTrue(SqlToySqlIdXmlResolver.hasDuplicateSqlIdInFile(xml.getRootTag().getSubTags()[0]));
        assertTrue(myFixture.doHighlighting().stream().anyMatch(info ->
                "Cannot resolve SqlToy sqlId 'missing_include' referenced by @include".equals(info.getDescription())));
        myFixture.configureByText("Missing.java", """
                class Missing { void query() { find("missing_query"); find("known_query"); } }
                """);
        var errors = myFixture.doHighlighting().stream().map(info -> info.getDescription())
                .filter(message -> message != null && message.startsWith("Cannot resolve SqlToy sqlId")).toList();
        assertEquals(List.of("Cannot resolve SqlToy sqlId 'missing_query' in XML"), errors);
    }

    private SqlToySqlIdReference literalReference() {
        var element = myFixture.getFile().findElementAt(myFixture.getEditor().getCaretModel().getOffset());
        var literal = PsiTreeUtil.getParentOfType(element, PsiLiteralExpression.class);
        assertNotNull(literal);
        return Arrays.stream(literal.getReferences()).filter(SqlToySqlIdReference.class::isInstance)
                .map(SqlToySqlIdReference.class::cast).findFirst().orElseThrow();
    }
}
