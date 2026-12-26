package com.ax.sqltoy;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.awt.datatransfer.DataFlavor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 用项目内的 Java / XML 文件验证控制台以外的编辑器功能。 */
public class SqlToyEditorRegressionTest extends BasePlatformTestCase {

    public void testJavaReferenceAndReverseNavigationAcrossDialects() {
        myFixture.addFileToProject("queries.sql.xml", """
                <sqltoy>
                    <sql id="mysql_order_list">select 5</sql>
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
        assertEquals(Set.of("order_list", "postgresql_order_list", "gaussdb_order_list",
                "vastbase_order_list", "mysql_order_list"), targets);
        assertEquals(List.of("order_list", "gaussdb_order_list", "postgresql_order_list",
                "vastbase_order_list", "mysql_order_list"), resolvedIds("order_list"));
        assertEquals(List.of("mysql_order_list", "order_list", "gaussdb_order_list",
                "postgresql_order_list", "vastbase_order_list"), resolvedIds("mysql_order_list"));
        assertEquals(List.of("postgresql_order_list", "order_list", "gaussdb_order_list",
                "vastbase_order_list", "mysql_order_list"), resolvedIds("postgresql_order_list"));
        assertEquals(file, assertOneElement(SqlToyJavaSqlIdResolver.findDialectLiteralTargets(
                getProject(), "mysql_order_list")).getContainingFile());
        var usage = assertOneElement(SqlToyJavaSqlIdResolver.findDialectLiteralTargets(getProject(), "gaussdb_order_list"));
        assertEquals(file, usage.getContainingFile());
        assertEquals("\"order_list\"", usage.getText());
    }

    private List<String> resolvedIds(String sqlId) {
        return SqlToySqlIdXmlResolver.findDialectTargets(getProject(), sqlId).stream()
                .map(SqlToySqlIdXmlResolver.SqlIdTarget::sqlId).toList();
    }

    public void testMySqlOnlyDefinitionSuppliesPreviewCopyAndMapKit() {
        String sql = """
                SELECT `order:column` FROM `order` # :ignored
                WHERE id IN (:ids) #[AND status=:status] LIMIT :size OFFSET :start""";
        var xml = myFixture.addFileToProject("mysql.sql.xml", """
                <sqltoy><sql id="mysql_recent">
                    <value><![CDATA[%s]]></value>
                    <cache-arg param="user" alias-name="ids"/>
                </sql></sqltoy>
                """.formatted(sql));
        myFixture.enableInspections(new SqlToyUnresolvedSqlIdInspection());
        myFixture.configureByText("Recent.java",
                "class Recent { void query() { find(\"re<caret>cent\"); } }");
        var reference = literalReference();
        assertEquals(xml, assertOneElement(reference.multiResolve(false)).getElement().getContainingFile());
        assertTrue(Arrays.stream(reference.getVariants())
                .anyMatch(value -> value instanceof LookupElement item && "mysql_recent".equals(item.getLookupString())));
        var highlights = myFixture.doHighlighting();
        assertFalse(highlights.stream().anyMatch(info ->
                info.getDescription() != null && info.getDescription().startsWith("Cannot resolve SqlToy sqlId")));
        assertTrue(highlights.stream().anyMatch(info -> info.getToolTip() != null
                && info.getToolTip().contains("`order:column`") && info.getToolTip().contains("#sqltoy-mapkit/")));
        var context = SqlToyGenerateMapKitIntention.resolveContext(reference.getElement());
        assertNotNull(context);
        assertEquals(List.of("user", "status", "size", "start"), context.parameterNames());
        assertTrue(new SqlToyCopySqlTooltipLinkHandler().handleLink("recent", myFixture.getEditor()));
        assertEquals(sql, CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
    }

    public void testExplicitMySqlIdAndUnprefixedIdSelectDifferentDefinitions() {
        myFixture.addFileToProject("variants.sql.xml", """
                <sqltoy>
                    <sql id="mysql_summary">SELECT `:fake` # :ignored</sql>
                    <sql id="summary">SELECT :original FROM dual</sql>
                </sqltoy>
                """);
        myFixture.configureByText("Summary.java",
                "class Summary { void query() { find(\"mysql_sum<caret>mary\"); } }");
        assertNull(SqlToyGenerateMapKitIntention.resolveContext(literalReference().getElement()));
        assertTrue(myFixture.doHighlighting().stream().anyMatch(info -> info.getToolTip() != null
                && info.getToolTip().contains("`:fake`") && !info.getToolTip().contains("#sqltoy-mapkit/")));
        assertEquals("\"mysql_summary\"", assertOneElement(SqlToyJavaSqlIdResolver
                .findDialectLiteralTargets(getProject(), "summary")).getText());
        myFixture.configureByText("DefaultSummary.java",
                "class DefaultSummary { void query() { find(\"sum<caret>mary\"); } }");
        var context = SqlToyGenerateMapKitIntention.resolveContext(literalReference().getElement());
        assertNotNull(context);
        assertEquals(List.of("original"), context.parameterNames());
        assertTrue(new SqlToyCopySqlTooltipLinkHandler().handleLink("summary", myFixture.getEditor()));
        assertEquals("SELECT :original FROM dual", CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor));
    }

    public void testMySqlKeepsIncludeExactAndMissingIdsUnresolved() {
        myFixture.enableInspections(new SqlToyUnresolvedIncludeInspection(), new SqlToyUnresolvedSqlIdInspection());
        var file = myFixture.configureByText("only_mysql.sql.xml", """
                <sqltoy>
                    <sql id="mysql_fields">`value`</sql>
                    <sql id="mysql_read">SELECT @include("mysql_fie<caret>lds"), @include("fields") FROM `items`</sql>
                </sqltoy>
                """);
        var reference = file.findReferenceAt(myFixture.getEditor().getCaretModel().getOffset());
        assertNotNull(reference);
        assertNotNull(reference.resolve());
        assertTrue(myFixture.doHighlighting().stream().anyMatch(info ->
                "Cannot resolve SqlToy sqlId 'fields' referenced by @include".equals(info.getDescription())));
        for (String prefix : List.of("mysql_", "gaussdb_", "postgresql_", "vastbase_")) {
            assertEquals(List.of(prefix), SqlToySqlIdXmlResolver.getDialectSqlIdCandidates(prefix));
        }
        myFixture.configureByText("Unknown.java",
                "class Unknown { void query() { find(\"mysql_missing\"); } }");
        assertTrue(myFixture.doHighlighting().stream().anyMatch(info ->
                "Cannot resolve SqlToy sqlId 'mysql_missing' in XML".equals(info.getDescription())));
    }

    public void testMySqlXmlHighlightingIsScopedToItsDefinition() {
        String xml = """
                <sqltoy>
                    <sql id="mysql_query"><value><![CDATA[
                        SELECT `order` FROM `sample` # :hidden
                        #[WHERE id=:actual]
                    ]]></value></sql>
                    <sql id="postgresql_query">SELECT data #>> :path FROM sample</sql>
                </sqltoy>
                """;
        myFixture.configureByText("mixed.sql.xml", xml);
        var highlighted = myFixture.doHighlighting().stream()
                .map(info -> xml.substring(info.getStartOffset(), info.getEndOffset()))
                .collect(Collectors.toSet());
        assertTrue(highlighted.containsAll(List.of("`order`", "`sample`", "# :hidden", ":actual", ":path")));
        assertFalse(highlighted.contains(":hidden"));
    }

    public void testConstantGutterResolvesMySqlOnlyDefinition() {
        myFixture.addFileToProject("mysql.sql.xml",
                "<sqltoy><sql id=\"mysql_list_recent\">SELECT 1</sql></sqltoy>");
        var file = myFixture.configureByText("MySqlConstantDao.java", """
                class MySqlConstantDao {
                    static final String QUERY = "list_recent";
                    void query() { findOne(QU<caret>ERY); }
                }
                """);
        var token = file.findElementAt(myFixture.getEditor().getCaretModel().getOffset());
        assertNotNull(token);
        List<RelatedItemLineMarkerInfo<?>> markers = new ArrayList<>();
        new SqlToySqlIdLineMarkerProvider().collectNavigationMarkers(token, markers);
        assertEquals("Navigate to SqlToy SQL: list_recent", assertOneElement(markers).getLineMarkerTooltip());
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
        assertTrue(SqlToyGenerateMapKitIntention.canGenerate(literal, target));
        assertFalse(SqlToyGenerateMapKitIntention.canGenerate(
                literal,
                new SqlToySqlIdXmlResolver.SqlIdTarget("no_param", literal, "test.sql.xml", "SELECT 1")
        ));
    }

    public void testTooltipHighlightAndOriginalSqlCopy() {
        String sql = "SELECT id FROM orders WHERE amount < :max";
        myFixture.addFileToProject("preview.sql.xml",
                "<sqltoy><sql id=\"order_preview\"><![CDATA[" + sql + "]]></sql></sqltoy>");
        myFixture.configureByText("Preview.java", "class Preview { String sqlId = \"order_preview\"; }");
        String html = new SqlToySqlHtmlHighlighter().toHtml(sql);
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
