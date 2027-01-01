package org.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.lang.ref.WeakReference;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests User Defined Collations. */
public class CollationTest {
    private Connection conn;
    private Statement stat;

    private static String valStr1 = "";
    private static String valStr2 = "";

    @BeforeEach
    public void connect() throws Exception {
        conn = DriverManager.getConnection("jdbc:sqlite:");
        stat = conn.createStatement();
    }

    @AfterEach
    public void close() throws SQLException {
        stat.close();
        conn.close();
    }

    @Test
    public void reverseCollation() throws SQLException {
        ArrayList<String> received = new ArrayList<>();
        Collation.create(
                conn,
                "REVERSE",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        received.add(str1);
                        received.add(str2);
                        return str1.compareTo(str2) * -1;
                    }
                });
        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate("insert into t values ('aaa');");
        stat.executeUpdate("insert into t values ('aba');");
        stat.executeUpdate("insert into t values ('aca');");
        ResultSet rs = stat.executeQuery("select c1 from t order by c1 collate REVERSE;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aca");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aba");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aaa");

        String[] expected = {"aba", "aca", "aaa"};
        assertThat(received.stream().distinct().sorted().toArray())
                .isEqualTo(Arrays.stream(expected).distinct().sorted().toArray());
    }

    @Test
    public void unicodeCollation() throws SQLException {
        ArrayList<String> received = new ArrayList<>();
        Collation.create(
                conn,
                "UNICODE",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        received.add(str1);
                        received.add(str2);

                        Collator collator = Collator.getInstance();
                        collator.setDecomposition(Collator.TERTIARY);
                        collator.setStrength(Collator.CANONICAL_DECOMPOSITION);

                        return collator.compare(str1, str2);
                    }
                });
        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate("insert into t values ('aec');");
        stat.executeUpdate("insert into t values ('aea');");
        stat.executeUpdate("insert into t values ('aéb');");
        ResultSet rs = stat.executeQuery("select c1 from t order by c1 collate UNICODE;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aea");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aéb");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("aec");

        String[] expected = {"aea", "aéb", "aec"};
        assertThat(received.stream().distinct().sorted().toArray())
                .isEqualTo(Arrays.stream(expected).distinct().sorted().toArray());
    }

    @Test
    public void twoCollationsNoConflict() throws SQLException {
        Collation.create(
                conn,
                "REVERSE",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        return str1.compareTo(str2) * -1;
                    }
                });
        Collation.create(
                conn,
                "NORMAL",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        return str1.compareTo(str2);
                    }
                });

        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate("insert into t values ('a');");
        stat.executeUpdate("insert into t values ('b');");
        stat.executeUpdate("insert into t values ('c');");

        ResultSet rs = stat.executeQuery("select c1 from t order by c1 collate REVERSE;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("c");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("b");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getString(1)).isEqualTo("a");

        ResultSet rs2 = stat.executeQuery("select c1 from t order by c1 collate NORMAL;");
        assertThat(rs2.next()).isTrue();
        assertThat(rs2.getString(1)).isEqualTo("a");
        assertThat(rs2.next()).isTrue();
        assertThat(rs2.getString(1)).isEqualTo("b");
        assertThat(rs2.next()).isTrue();
        assertThat(rs2.getString(1)).isEqualTo("c");

        ResultSet rs3 = stat.executeQuery("select c1 from t order by c1 collate REVERSE;");
        assertThat(rs3.next()).isTrue();
        assertThat(rs3.getString(1)).isEqualTo("c");
        assertThat(rs3.next()).isTrue();
        assertThat(rs3.getString(1)).isEqualTo("b");
        assertThat(rs3.next()).isTrue();
        assertThat(rs3.getString(1)).isEqualTo("a");
    }

    @Test
    public void validateSpecialCharactersAreCorrectlyPassedToJava() throws SQLException {
        ArrayList<String> received = new ArrayList<>();
        Collation.create(
                conn,
                "UNICODE",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        received.add(str1);
                        received.add(str2);

                        Collator collator = Collator.getInstance();
                        collator.setDecomposition(Collator.TERTIARY);
                        collator.setStrength(Collator.CANONICAL_DECOMPOSITION);

                        return collator.compare(str1, str2);
                    }
                });
        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate("insert into t values ('😀');");
        stat.executeUpdate("insert into t values ('おはよう');");
        stat.executeUpdate("insert into t values ('你好');");
        stat.executeUpdate("insert into t values ('안녕하세요');");
        stat.executeQuery("select c1 from t order by c1 collate UNICODE;");

        String[] expected = {"😀", "おはよう", "你好", "안녕하세요"};

        assertThat(received.stream().distinct().sorted().toArray())
                .isEqualTo(Arrays.stream(expected).distinct().sorted().toArray());
    }

    @Test
    public void comparedStringsAreNotRetainedDuringSort() throws SQLException {
        List<WeakReference<String>> compared = new ArrayList<>();
        AtomicBoolean released = new AtomicBoolean();
        Collation.create(
                conn,
                "TRACKED",
                new Collation() {
                    private int calls = 0;

                    @Override
                    protected int xCompare(String str1, String str2) {
                        calls++;
                        if (calls <= 100) {
                            compared.add(new WeakReference<>(str1));
                            compared.add(new WeakReference<>(str2));
                        } else if (calls == 1000) {
                            released.set(anyCollected(compared));
                        }
                        return str1.compareTo(str2);
                    }
                });
        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate(
                "with recursive r(i) as (select 1 union all select i + 1 from r where i < 1000)"
                        + " insert into t select hex(randomblob(8)) from r;");
        // the whole sort runs inside the first step, so strings compared early on must become
        // collectable before it ends
        try (ResultSet rs = stat.executeQuery("select c1 from t order by c1 collate TRACKED;")) {
            assertThat(rs.next()).isTrue();
        }
        assertThat(released).isTrue();
    }

    private static boolean anyCollected(List<? extends WeakReference<?>> refs) {
        for (int i = 0; i < 10; i++) {
            System.gc();
            if (refs.stream().anyMatch(ref -> ref.get() == null)) return true;
        }
        return false;
    }

    @Test
    public void destroy() throws SQLException {
        Collation.create(
                conn,
                "c1",
                new Collation() {
                    @Override
                    protected int xCompare(String str1, String str2) {
                        valStr1 = str1;
                        valStr2 = str2;
                        return str1.compareTo(str2) * -1;
                    }
                });
        stat.executeUpdate("create table t (c1);");
        stat.executeUpdate("insert into t values ('a');");
        stat.executeUpdate("insert into t values ('b');");
        stat.executeQuery("select c1 from t order by c1 collate c1;");

        assertThat(valStr1).isEqualTo("a");
        assertThat(valStr2).isEqualTo("b");

        Collation.destroy(conn, "c1");
        Collation.destroy(conn, "c1");
    }

    /** Orders numbers, and throws a NumberFormatException for any other text. */
    private static class NumericCollation extends Collation {
        private int failures = 0;

        @Override
        protected int xCompare(String str1, String str2) {
            try {
                return Integer.compare(Integer.parseInt(str1), Integer.parseInt(str2));
            } catch (NumberFormatException e) {
                failures++;
                throw e;
            }
        }
    }

    private NumericCollation createNumericTable() throws SQLException {
        NumericCollation collation = new NumericCollation();
        Collation.create(conn, "NUMERIC_TEXT", collation);
        stat.executeUpdate("create table t (c1 text collate NUMERIC_TEXT);");
        stat.executeUpdate("create index t_c1 on t (c1);");
        stat.executeUpdate(
                "with recursive r(i) as (select 100 union all select i + 1 from r where i < 299)"
                        + " insert into t select i from r;");
        return collation;
    }

    private void assertIntactTable(int rows) throws SQLException {
        try (ResultSet rs = stat.executeQuery("select count(*) from t;")) {
            assertThat(rs.getInt(1)).isEqualTo(rows);
        }
        try (ResultSet rs = stat.executeQuery("pragma integrity_check;")) {
            assertThat(rs.getString(1)).isEqualTo("ok");
        }
    }

    @Test
    public void throwingCollationRollsBackInsert() throws SQLException {
        NumericCollation collation = createNumericTable();

        assertThatExceptionOfType(NumberFormatException.class)
                .isThrownBy(
                        () -> stat.executeUpdate("insert into t values ('500'), ('abc'), ('501');"))
                .withMessageContaining("abc");
        assertThat(collation.failures).isEqualTo(1);

        // the next statement is not affected
        stat.executeUpdate("insert into t values ('502');");
        assertIntactTable(201);
    }

    @Test
    public void throwingCollationRollsBackInsertReturning() throws SQLException {
        createNumericTable();

        assertThatExceptionOfType(NumberFormatException.class)
                .isThrownBy(() -> stat.executeQuery("insert into t values ('abc') returning c1;"));

        assertIntactTable(200);
    }

    @Test
    public void throwingCollationNotifiesListenersOfRollback() throws SQLException {
        createNumericTable();
        List<String> events = new ArrayList<>();
        ((SQLiteConnection) conn)
                .addCommitListener(
                        new SQLiteCommitListener() {
                            @Override
                            public void onCommit() {
                                events.add("commit");
                            }

                            @Override
                            public void onRollback() {
                                events.add("rollback");
                            }
                        });

        assertThatExceptionOfType(NumberFormatException.class)
                .isThrownBy(() -> stat.executeUpdate("insert into t values ('abc');"));
        stat.executeUpdate("insert into t values ('500');");

        assertThat(events).containsExactly("rollback", "commit");
    }

    @Test
    public void throwingCollationStopsSort() throws SQLException {
        NumericCollation collation = createNumericTable();
        stat.executeUpdate("create table u (c1);");
        stat.executeUpdate("insert into u values ('3'), ('abc'), ('1'), ('def'), ('2');");

        assertThatExceptionOfType(NumberFormatException.class)
                .isThrownBy(
                        () ->
                                stat.executeQuery(
                                        "select c1 from u order by c1 collate NUMERIC_TEXT;"));
        assertThat(collation.failures).isEqualTo(1);

        // nothing was written, so there is nothing to refuse later on
        stat.executeUpdate("insert into t values ('500');");
        assertIntactTable(201);
    }

    @Test
    public void throwingCollationDuringPrepareDoesNotLeakStatement() throws SQLException {
        createNumericTable();
        // SQLite compares the constants with the sampled index entries to plan the query
        stat.executeUpdate("analyze;");

        assertThatExceptionOfType(NumberFormatException.class)
                .isThrownBy(
                        () -> {
                            try (PreparedStatement prep =
                                    conn.prepareStatement(
                                            "select * from t where c1 > 'abc' and c1 < 'abd';")) {
                                prep.executeQuery();
                            }
                        });

        // fails if a statement is left open
        conn.close();
    }
}
