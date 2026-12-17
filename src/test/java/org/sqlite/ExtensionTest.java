package org.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.assertj.core.data.Offset.offset;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.DisabledInNativeImage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

public class ExtensionTest {
    Connection conn;
    Statement stat;

    @BeforeEach
    public void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:sqlite:");
        stat = conn.createStatement();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (stat != null) {
            stat.close();
        }
        if (conn != null) {
            conn.close();
        }
    }

    @Test
    public void loadExtensionEnabled() throws Exception {
        SQLiteConnection connection =
                (SQLiteConnection)
                        DriverManager.getConnection(
                                "jdbc:sqlite::memory:?enable_load_extension=true");
        assertThat(connection.getDatabase().getConfig().isEnabledLoadExtension()).isTrue();
    }

    @Test
    public void extFTS3() throws Exception {
        stat.execute("create virtual table recipe using fts3(name, ingredients)");
        stat.execute(
                "insert into recipe (name, ingredients) values('broccoli stew', 'broccoli peppers cheese tomatoes')");
        stat.execute(
                "insert into recipe (name, ingredients) values('pumpkin stew', 'pumpkin onions garlic celery')");

        ResultSet rs =
                stat.executeQuery(
                        "select rowid, name, ingredients from recipe where ingredients match 'onions'");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(2)).isEqualTo("pumpkin stew");
    }

    @Test
    public void extFTS5() throws Exception {
        stat.execute("create virtual table recipe using fts5(name, ingredients)");
        stat.execute(
                "insert into recipe (name, ingredients) values('broccoli stew', 'broccoli peppers cheese tomatoes')");
        stat.execute(
                "insert into recipe (name, ingredients) values('pumpkin stew', 'pumpkin onions garlic celery')");

        ResultSet rs =
                stat.executeQuery(
                        "select rowid, name, ingredients from recipe where recipe match 'onions'");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(2)).isEqualTo("pumpkin stew");
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void extFunctions() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        {
            ResultSet rs = stat.executeQuery("select reverse(\"ACGT\")");
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).isEqualTo("TGCA");
            rs.close();
        }
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void extFunctionsTruncatedUtf8() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // A text value that ends in a truncated multibyte sequence: the lead byte
        // announces more trailing bytes than the value actually holds. The utf-8
        // reader behind these functions used to read those missing bytes past the
        // terminating nul, a heap over-read. Each lead byte below claims 1, 2 and 3
        // trailing bytes respectively, so all three trailing-byte cases are covered.
        String[] truncated = {"x'c3'", "x'e0'", "x'f0'", "x'f4'"};
        for (String value : truncated) {
            String text = "cast(" + value + " as text)";
            // every call site of the reader
            assertReturnsRow("select reverse(" + text + ")");
            assertReturnsRow("select proper(" + text + ")");
            assertReturnsRow("select leftstr(" + text + ", 1)");
            assertReturnsRow("select rightstr(" + text + ", 1)");
            assertReturnsRow("select charindex('a', " + text + ")");
            assertReturnsRow("select strfilter(" + text + ", 'a')");
            assertReturnsRow("select difference(" + text + ", 'abc')");
        }

        // well-formed multibyte input still decodes as before
        ResultSet rs = stat.executeQuery("select reverse('a£€')");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("€£a");
        rs.close();
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void strfilterMatchingWiderCharacter() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // strfilter sizes its output buffer by the byte length of the searched
        // string, but when a character is kept it used to copy the matching
        // character's bytes from the filter string. A single-byte searched
        // character (here the invalid byte 0xff, which decodes to U+FFFD) that
        // matches a wider filter character (U+FFFD, three bytes) made the copy
        // write more bytes than were allocated, a heap overflow. The overflow is
        // small enough to land in allocator slack, so check the bytes instead:
        // the kept character must be the searched string's own 0xff, not the
        // filter's EF BF BD. getString cannot tell them apart, hence hex().
        ResultSet rs = stat.executeQuery("select hex(strfilter(cast(x'ff' as text), char(65533)))");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("FF");
        rs.close();

        // well-formed input where a kept character is multibyte still filters
        rs = stat.executeQuery("select strfilter('a£b€c', '£€')");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("£€");
        rs.close();
    }

    @ParameterizedTest
    @MethodSource("undefinedAggregateCases")
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void stdevVarianceUndefinedReturnsNull(String function, String inputSql)
            throws Exception {
        Utils.assumeJdbcExtensions(conn);
        String sql = "SELECT " + function + "(a) FROM (" + inputSql + ") AS t";
        try (ResultSet rs = stat.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject(1)).isNull();
            assertThat(rs.wasNull()).isTrue();
        }
    }

    static Stream<Arguments> undefinedAggregateCases() {
        return Stream.of("stdev", "variance")
                .flatMap(
                        fn ->
                                Stream.of(
                                                "SELECT 1 AS a WHERE 0",
                                                "SELECT NULL AS a",
                                                "SELECT NULL AS a UNION ALL SELECT NULL",
                                                "SELECT 1 AS a",
                                                "SELECT 1.5 AS a",
                                                "SELECT NULL AS a UNION ALL SELECT 2 AS a UNION ALL SELECT NULL")
                                        .map(input -> Arguments.of(fn, input)));
    }

    @ParameterizedTest
    @MethodSource("definedAggregateCases")
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void stdevVarianceDefinedCalculates(String function, String inputSql, double expected)
            throws Exception {
        Utils.assumeJdbcExtensions(conn);
        String sql = "SELECT " + function + "(a) FROM (" + inputSql + ") AS t";
        try (ResultSet rs = stat.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getObject(1)).isNotNull();
            assertThat(rs.wasNull()).isFalse();
            assertThat(rs.getDouble(1)).isCloseTo(expected, offset(1e-12));
        }
    }

    static Stream<Arguments> definedAggregateCases() {
        return Stream.of(
                Arguments.of("stdev", "SELECT 1 AS a UNION ALL SELECT 2", Math.sqrt(0.5)),
                Arguments.of("stdev", "SELECT 5 AS a UNION ALL SELECT 5", 0.0),
                Arguments.of(
                        "stdev",
                        "SELECT 1 AS a UNION ALL SELECT NULL UNION ALL SELECT 2",
                        Math.sqrt(0.5)),
                Arguments.of("variance", "SELECT 1 AS a UNION ALL SELECT 2", 0.5),
                Arguments.of("variance", "SELECT 5 AS a UNION ALL SELECT 5", 0.0),
                Arguments.of(
                        "variance", "SELECT 1 AS a UNION ALL SELECT NULL UNION ALL SELECT 2", 0.5));
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    public void modeAndQuartilesOverSortedValues() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // mode, lower_quartile and upper_quartile collect their values in a binary
        // tree that was never balanced, so values arriving in sorted order built a
        // tree as deep as the number of rows. Inserting took quadratic time, and the
        // recursive walk over the tree overflowed the native stack and killed the
        // JVM somewhere between 25k and 100k rows, depending on the stack size.
        for (String order : new String[] {"asc", "desc"}) {
            ResultSet rs =
                    stat.executeQuery(
                            "with recursive t(x) as (select 1 union all select x + 1 from t where x < 100000) "
                                    + "select mode(x), lower_quartile(x), upper_quartile(x) "
                                    + "from (select x from t union all select 4242 order by x "
                                    + order
                                    + ")");
            assertThat(rs.next()).isTrue();
            assertThat(rs.getLong(1)).isEqualTo(4242);
            assertThat(rs.getLong(2)).isEqualTo(25000);
            assertThat(rs.getLong(3)).isEqualTo(75000);
            rs.close();
        }
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void rightstrNegativeLength() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // rightstr skips (length - n) characters before copying, so a negative n
        // made it skip more characters than the value holds and step on past the
        // terminating nul into adjacent heap. Small values failed with a bogus
        // SQLITE_NOMEM, large ones crashed the JVM. A negative n now gives an
        // empty string, the same as leftstr.
        ResultSet rs = stat.executeQuery("select rightstr('abc', -1), leftstr('abc', -1)");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("");
        assertThat(rs.getString(2)).isEqualTo("");
        rs.close();

        // non-negative lengths behave as before
        rs = stat.executeQuery("select rightstr('a£€', 2), rightstr('abc', 5), rightstr('abc', 0)");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("£€");
        assertThat(rs.getString(2)).isEqualTo("abc");
        assertThat(rs.getString(3)).isEqualTo("");
        rs.close();
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void replicateOversizedResultRaisesTooBig() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // replicate computed the result length as (length * n) in a 64-bit
        // variable but passed it to sqlite3_malloc, which takes a 32-bit int.
        // For results above 2^31-1 bytes the allocation size was truncated to
        // a smaller value and the copy loop wrote the full 64-bit length,
        // overrunning the buffer and crashing the JVM. The length is now
        // checked against the connection's SQLITE_LIMIT_LENGTH before
        // allocating, the way core's own string functions do, so oversized
        // results raise SQLITE_TOOBIG instead.
        assertThatThrownBy(() -> stat.executeQuery("select replicate('0123456789', 582293937)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("too big");
    }

    private void assertReturnsRow(String sql) throws Exception {
        try (ResultSet rs = stat.executeQuery(sql)) {
            assertThat(rs.next()).isTrue();
            rs.getString(1);
        }
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void modeAndQuartilesKeep64BitIntegers() throws Exception {
        Utils.assumeJdbcExtensions(conn);

        // mode, lower_quartile and upper_quartile store integer values as 64-bit
        // but used to read them back as int when producing the result, so anything
        // outside the 32-bit range came back truncated to its low 32 bits.
        ResultSet rs =
                stat.executeQuery(
                        "with t(x) as (values (-6000000000), (-6000000000), (7),"
                                + " (5000000000), (5000000000), (5000000000))"
                                + " select mode(x), lower_quartile(x), upper_quartile(x) from t");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getLong(1)).isEqualTo(5000000000L);
        assertThat(rs.getLong(2)).isEqualTo(-6000000000L);
        assertThat(rs.getLong(3)).isEqualTo(5000000000L);
        rs.close();
    }

    @Test
    @DisabledInNativeImage // assertj Assumptions do not work in native-image tests
    public void dbstat() throws Exception {
        assumeThat(Utils.getCompileOptions(conn))
                .as("SQLite has to be compiled with ENABLE_DBSTAT_VTAB")
                .contains("ENABLE_DBSTAT_VTAB");

        {
            boolean result = stat.execute("SELECT * FROM dbstat");
            assertThat(result).isTrue();
        }
    }
}
