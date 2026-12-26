package com.ax.sqltoy;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import junit.framework.TestCase;

import java.util.ArrayList;
import java.util.List;

public class SqlToyMySqlLexerTest extends TestCase {

    public void testQuotedNamesAndFunctions() {
        String sql = """
                SELECT `o`.`from` AS `my``alias`, IFNULL(price, 0), DATE_FORMAT(dt, '%Y'),
                       GROUP_CONCAT(name SEPARATOR ',') FROM `db`.`order` AS `o`
                WHERE id=:id LIMIT :size OFFSET :start""";
        assertEquals(List.of("`db`", "`order`"), tokens(sql, SqlToySqlTokenTypes.TABLE));
        assertEquals(List.of("`o`", "`o`"), tokens(sql, SqlToySqlTokenTypes.TABLE_ALIAS));
        assertEquals(List.of("`my``alias`"), tokens(sql, SqlToySqlTokenTypes.ALIAS));
        assertEquals(List.of("`from`", "price", "dt", "name", "id"), tokens(sql, SqlToySqlTokenTypes.IDENTIFIER));
        assertEquals(List.of("IFNULL", "DATE_FORMAT", "GROUP_CONCAT"), tokens(sql, SqlToySqlTokenTypes.FUNCTION));
        assertEquals(List.of(":id", ":size", ":start"), tokens(sql, SqlToySqlTokenTypes.PARAMETER));
        assertTrue(tokens(sql, TokenType.BAD_CHARACTER).isEmpty());
    }

    public void testInsertAndReplace() {
        String sql = "insert ignore into `orders` (id) values (:id) on duplicate key update `name`=REPLACE(:n,'a','b')";
        assertEquals(List.of("insert", "ignore", "into", "values", "on", "duplicate", "key", "update"),
                tokens(sql, SqlToySqlTokenTypes.KEYWORD));
        assertEquals(List.of("`orders`"), tokens(sql, SqlToySqlTokenTypes.TABLE));
        assertEquals(List.of("REPLACE"), tokens(sql, SqlToySqlTokenTypes.FUNCTION));
        assertEquals(List.of("REPLACE", "INTO", "VALUES"),
                tokens("REPLACE INTO `orders` VALUES (:id)", SqlToySqlTokenTypes.KEYWORD));
    }

    public void testUpdateIgnoreAndQuotedTableName() {
        String sql = "UPDATE IGNORE `db`.`orders` AS `o` SET `o`.`status` = :status WHERE `o`.`id` = :id";
        assertEquals(List.of("UPDATE", "IGNORE", "AS", "SET", "WHERE"),
                tokens(sql, SqlToySqlTokenTypes.KEYWORD));
        assertEquals(List.of("`db`", "`orders`"), tokens(sql, SqlToySqlTokenTypes.TABLE));
        assertEquals(List.of("`o`", "`o`", "`o`"), tokens(sql, SqlToySqlTokenTypes.TABLE_ALIAS));
        assertEquals(List.of("`status`", "`id`"), tokens(sql, SqlToySqlTokenTypes.IDENTIFIER));
        assertEquals(List.of(":status", ":id"), tokens(sql, SqlToySqlTokenTypes.PARAMETER));

        String quotedKeywordTable = "UPDATE `ignore` SET `name` = :name";
        assertEquals(List.of("UPDATE", "SET"), tokens(quotedKeywordTable, SqlToySqlTokenTypes.KEYWORD));
        assertEquals(List.of("`ignore`"), tokens(quotedKeywordTable, SqlToySqlTokenTypes.TABLE));
        assertEquals(List.of("`name`"), tokens(quotedKeywordTable, SqlToySqlTokenTypes.IDENTIFIER));
    }

    public void testEscapesCommentsAndSqlToyMacros() {
        String sql = """
                SELECT 'don\\'t :ignored', "a\\" :fake", 'it''s :alsoFake', `x``:notAnArg`
                # :inComment
                FROM `order` WHERE id=/* :ignored */:id -- :ignored
                #[AND qty--:discount > :min] #tail :no
                @loop(:ids, 'x=:inside') @secure-loop(:ids, 'x') @include('fields')""";
        assertEquals(List.of("id", "discount", "min", "ids"),
                SqlToySqlParameterExtractor.extractParameterNames(sql, "mysql_query"));
        assertEquals(List.of("#"), tokens(sql, SqlToySqlTokenTypes.DIRECTIVE));
        assertEquals(List.of("@loop", "@secure-loop", "@include"), tokens(sql, SqlToySqlTokenTypes.FUNCTION));
        assertEquals(List.of("# :inComment", "-- :ignored", "#tail :no"), tokens(sql, SqlToySqlTokenTypes.LINE_COMMENT));
        assertEquals(List.of("real"), SqlToySqlParameterExtractor.extractParameterNames(
                "SELECT :real, `unfinished :partial", "mysql_edit"));
    }

    public void testOtherDialectsKeepHashOperatorsAndStringRules() {
        String sql = "SELECT payload #>> :path, 'x\\' AS label, :value FROM t #[WHERE id=:id]";
        for (String id : List.of("query", "postgresql_query", "gaussdb_query", "vastbase_query", "other_mysql_query")) {
            assertEquals(id, List.of("path", "value", "id"), SqlToySqlParameterExtractor.extractParameterNames(sql, id));
        }
    }

    private List<String> tokens(String text, IElementType type) {
        var lexer = new SqlToySqlLexer("mysql_query");
        lexer.start(text);
        List<String> result = new ArrayList<>();
        while (lexer.getTokenType() != null) {
            if (lexer.getTokenType() == type) {
                result.add(lexer.getTokenText());
            }
            lexer.advance();
        }
        return result;
    }
}
