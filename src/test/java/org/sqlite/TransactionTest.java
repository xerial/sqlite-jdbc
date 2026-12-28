package org.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.io.File;
import java.sql.*;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.sqlite.SQLiteConfig.TransactionMode;

/**
 * These tests assume that Statements and PreparedStatements are working as per normal and test the
 * interactions of commit(), rollback() and setAutoCommit(boolean) with multiple connections to the
 * same db.
 */
public class TransactionTest {
    private Connection conn1, conn2, conn3;
    private Statement stat1, stat2, stat3;

    boolean done = false;

    @BeforeEach
    public void connect(@TempDir File tempDir) throws Exception {
        File tmpFile = File.createTempFile("test-trans", ".db", tempDir);

        Properties prop = new Properties();
        prop.setProperty("shared_cache", "false");

        conn1 = DriverManager.getConnection("jdbc:sqlite:" + tmpFile.getAbsolutePath(), prop);
        conn2 = DriverManager.getConnection("jdbc:sqlite:" + tmpFile.getAbsolutePath(), prop);
        conn3 = DriverManager.getConnection("jdbc:sqlite:" + tmpFile.getAbsolutePath(), prop);

        stat1 = conn1.createStatement();
        stat2 = conn2.createStatement();
        stat3 = conn3.createStatement();
    }

    @AfterEach
    public void close() throws Exception {
        stat1.close();
        stat2.close();
        stat3.close();
        conn1.close();
        conn2.close();
        conn3.close();
    }

    private void failedUpdatedPreventedFutureRollback(boolean prepared) throws SQLException {
        stat1.execute("create table test (c1);");
        stat1.execute("insert into test values (1);");

        // First transaction starts
        conn1.setAutoCommit(false);
        stat1.execute("insert into test values (2);");

        final PreparedStatement pstat2 =
                prepared ? conn2.prepareStatement("insert into test values (3);") : null;

        // Second transaction starts and tries to complete but fails because first is still running
        boolean gotException = false;
        try {
            ((SQLiteConnection) conn2).setBusyTimeout(10);
            conn2.setAutoCommit(false);
            if (pstat2 != null) {
                // The prepared case would fail regardless of whether this was "execute" or
                // "executeUpdate"
                pstat2.execute();
            } else {
                // If you changed this to "executeUpdate" instead of "execute", the test would pass
                stat2.execute("insert into test values (3);");
            }
        } catch (SQLException e) {
            if (e.getMessage().contains("is locked")) {
                gotException = true;
            } else {
                throw e;
            }
        }
        assertThat(gotException).isTrue();
        conn2.rollback();
        // The test would fail here: the trivial "transaction" created in between the rollback we
        // just
        // did and this point would fail to commit because "SQL statements in progress"
        conn2.setAutoCommit(true);

        // First transaction completes
        conn1.setAutoCommit(true);

        // Second transaction retries
        conn2.setAutoCommit(false);
        if (pstat2 != null) {
            pstat2.execute();
        } else {
            stat2.execute("insert into test values (3);");
        }
        conn2.setAutoCommit(true);

        final ResultSet rs = stat1.executeQuery("select c1 from test");
        final Set<Integer> seen = new HashSet<>();
        while (rs.next()) {
            assertThat(seen.add(rs.getInt(1))).isTrue();
        }

        assertThat(seen).containsExactlyInAnyOrder(1, 2, 3);
    }

    @Test
    public void failedUpdatePreventedFutureRollbackUnprepared() throws SQLException {
        failedUpdatedPreventedFutureRollback(false);
    }

    @Test
    public void failedUpdatePreventedFutureRollbackPrepared() throws SQLException {
        failedUpdatedPreventedFutureRollback(true);
    }

    @Test
    public void multiConn() throws SQLException {
        stat1.executeUpdate("create table test (c1);");
        stat1.executeUpdate("insert into test values (1);");
        stat2.executeUpdate("insert into test values (2);");
        stat3.executeUpdate("insert into test values (3);");

        ResultSet rs = stat1.executeQuery("select sum(c1) from test;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(6);
        rs.close();

        rs = stat3.executeQuery("select sum(c1) from test;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(6);
        rs.close();
    }

    @Test
    public void locking() throws SQLException {
        stat1.executeUpdate("create table test (c1);");
        stat1.executeUpdate("begin immediate;");
        stat2.executeUpdate("select * from test;");
    }

    @Test
    public void insert() throws SQLException {
        ResultSet rs;
        String countSql = "select count(*) from trans;";

        stat1.executeUpdate("create table trans (c1);");
        conn1.setAutoCommit(false);

        assertThat(stat1.executeUpdate("insert into trans values (4);")).isEqualTo(1);

        // transaction not yet committed, conn1 can see, conn2 can not
        rs = stat1.executeQuery(countSql);
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(1);
        rs.close();
        rs = stat2.executeQuery(countSql);
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(0);
        rs.close();

        conn1.commit();

        // all connects can see data
        rs = stat2.executeQuery(countSql);
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(1);
        rs.close();
    }

    @Test
    public void rollback() throws SQLException {
        String select = "select * from trans;";
        ResultSet rs;

        stat1.executeUpdate("create table trans (c1);");
        conn1.setAutoCommit(false);
        stat1.executeUpdate("insert into trans values (3);");

        rs = stat1.executeQuery(select);
        assertThat(rs.next()).isTrue();
        rs.close();

        conn1.rollback();

        rs = stat1.executeQuery(select);
        assertThat(rs.next()).isFalse();
        rs.close();
    }

    @Test
    public void multiRollback() throws SQLException {
        ResultSet rs;

        stat1.executeUpdate("create table t (c1);");
        conn1.setAutoCommit(false);
        stat1.executeUpdate("insert into t values (1);");
        conn1.commit();
        stat1.executeUpdate("insert into t values (1);");
        conn1.rollback();
        stat1.addBatch("insert into t values (2);");
        stat1.addBatch("insert into t values (3);");
        stat1.executeBatch();
        conn1.commit();
        stat1.addBatch("insert into t values (7);");
        stat1.executeBatch();
        conn1.rollback();
        stat1.executeUpdate("insert into t values (4);");
        conn1.setAutoCommit(true);
        stat1.executeUpdate("insert into t values (5);");
        conn1.setAutoCommit(false);
        PreparedStatement p = conn1.prepareStatement("insert into t values (?);");
        p.setInt(1, 6);
        p.executeUpdate();
        p.setInt(1, 7);
        p.executeUpdate();

        // conn1 can see (1+...+7), conn2 can see (1+...+5)
        rs = stat1.executeQuery("select sum(c1) from t;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(1 + 2 + 3 + 4 + 5 + 6 + 7);
        rs.close();
        rs = stat2.executeQuery("select sum(c1) from t;");
        assertThat(rs.next()).isTrue();
        assertThat(rs.getInt(1)).isEqualTo(1 + 2 + 3 + 4 + 5);
        rs.close();
    }

    @Test
    public void transactionsDontMindReads() throws SQLException {
        stat1.executeUpdate("create table t (c1);");
        stat1.executeUpdate("insert into t values (1);");
        stat1.executeUpdate("insert into t values (2);");
        ResultSet rs = stat1.executeQuery("select * from t;");
        assertThat(rs.next()).isTrue(); // select is open

        conn2.setAutoCommit(false);
        stat1.executeUpdate("insert into t values (2);");

        rs.close();
        conn2.commit();
    }

    @Test
    public void secondConnWillWait() throws Exception {
        stat1.executeUpdate("create table t (c1);");
        stat1.executeUpdate("insert into t values (1);");
        stat1.executeUpdate("insert into t values (2);");
        ResultSet rs = stat1.executeQuery("select * from t;");
        assertThat(rs.next()).isTrue();

        final TransactionTest lock = this;
        lock.done = false;
        new Thread(
                        () -> {
                            try {
                                stat2.executeUpdate("insert into t values (3);");
                            } catch (SQLException e) {
                                e.printStackTrace();
                                return;
                            }

                            synchronized (lock) {
                                lock.done = true;
                                lock.notify();
                            }
                        })
                .start();

        Thread.sleep(100);
        rs.close();

        synchronized (lock) {
            if (!lock.done) {
                lock.wait(5000);
                if (!lock.done) {
                    throw new Exception("should be done");
                }
            }
        }
    }

    @Test
    public void secondConnMustTimeout() throws SQLException {
        stat1.setQueryTimeout(1);
        stat1.executeUpdate("create table t (c1);");
        stat1.executeUpdate("insert into t values (1);");
        stat1.executeUpdate("insert into t values (2);");
        ResultSet rs = stat1.executeQuery("select * from t;");
        assertThat(rs.next()).isTrue();

        ((SQLiteConnection) conn2).setBusyTimeout(10);
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(
                        () -> stat2.executeUpdate("insert into t values (3);")); // can't be done
    }

    //    @Test(expected= SQLException.class)
    @Test
    public void cantUpdateWhileReading() throws SQLException {
        stat1.executeUpdate("create table t (c1);");
        stat1.executeUpdate("insert into t values (1);");
        stat1.executeUpdate("insert into t values (2);");
        ResultSet rs = conn1.createStatement().executeQuery("select * from t;");
        assertThat(rs.next()).isTrue();

        // commit now succeeds since sqlite 3.6.5
        stat1.executeUpdate("insert into t values (3);"); // can't be done
    }

    @Test
    public void cantCommit() {
        assertThatExceptionOfType(SQLException.class).isThrownBy(() -> conn1.commit());
    }

    @Test
    public void cantRollback() {
        assertThatExceptionOfType(SQLException.class).isThrownBy(() -> conn1.rollback());
    }

    @Test
    public void transactionModes(@TempDir File tempDir) throws Exception {
        File tmpFile = File.createTempFile("test-trans", ".db", tempDir);

        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tmpFile.getAbsolutePath());

        // deferred
        try (SQLiteConnection con = (SQLiteConnection) ds.getConnection()) {
            assertThat(con.getConnectionConfig().getTransactionMode())
                    .isEqualTo(TransactionMode.DEFERRED);
            assertThat(con.getConnectionConfig().transactionPrefix()).isEqualTo("begin;");
            runUpdates(con, "tbl1");
        }

        ds.setTransactionMode(TransactionMode.DEFERRED.name());
        try (SQLiteConnection con = (SQLiteConnection) ds.getConnection()) {
            assertThat(con.getConnectionConfig().getTransactionMode())
                    .isEqualTo(TransactionMode.DEFERRED);
            assertThat(con.getConnectionConfig().transactionPrefix()).isEqualTo("begin;");
        }

        // immediate
        ds.setTransactionMode(TransactionMode.IMMEDIATE.name());
        try (SQLiteConnection con = (SQLiteConnection) ds.getConnection()) {
            assertThat(con.getConnectionConfig().getTransactionMode())
                    .isEqualTo(TransactionMode.IMMEDIATE);
            assertThat(con.getConnectionConfig().transactionPrefix()).isEqualTo("begin immediate;");
            runUpdates(con, "tbl2");
        }

        // exclusive
        ds.setTransactionMode(TransactionMode.EXCLUSIVE.name());
        try (SQLiteConnection con = (SQLiteConnection) ds.getConnection()) {
            assertThat(con.getConnectionConfig().getTransactionMode())
                    .isEqualTo(TransactionMode.EXCLUSIVE);
            assertThat(con.getConnectionConfig().transactionPrefix()).isEqualTo("begin exclusive;");
            runUpdates(con, "tbl3");
        }
    }

    public void runUpdates(Connection con, String table) throws SQLException {
        Statement stat = con.createStatement();

        con.setAutoCommit(false);
        stat.execute("create table " + table + "(id)");
        stat.executeUpdate("insert into " + table + " values(1)");
        stat.executeUpdate("insert into " + table + " values(2)");
        con.commit();

        ResultSet rs = stat.executeQuery("select * from " + table);
        rs.next();
        assertThat(rs.getInt(1)).isEqualTo(1);
        rs.next();
        assertThat(rs.getInt(1)).isEqualTo(2);
        rs.close();
        con.close();
    }

    private int count() throws SQLException {
        try (ResultSet rs = stat1.executeQuery("select count(*) from test")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"IMMEDIATE", "EXCLUSIVE"})
    public void commitAndRollbackStartATransactionWhenTheDatabaseIsLocked(TransactionMode mode)
            throws SQLException {
        stat1.execute("create table test (c1);");
        SQLiteConnection conn = (SQLiteConnection) conn1;
        conn.setBusyTimeout(0);
        conn1.setAutoCommit(false);
        conn.setTransactionMode(mode);

        // the transactions that follow commit() and rollback() can't take the write lock
        conn2.setAutoCommit(false);
        stat2.execute("insert into test values (2);");
        conn1.commit();
        conn1.rollback();
        conn2.rollback();

        stat1.execute("insert into test values (1);");
        conn1.rollback();
        assertThat(count()).isEqualTo(0);

        stat1.execute("insert into test values (1);");
        conn1.commit();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    public void commitAndRollbackStartATransactionWhenSQLiteEndedThePreviousOne()
            throws SQLException {
        stat1.execute("create table test (c1 unique);");
        conn1.setAutoCommit(false);
        stat1.execute("insert into test values (1);");
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> stat1.execute("insert or rollback into test values (1);"));
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> conn1.rollback())
                .withMessageContaining("no transaction is active");

        stat1.execute("insert into test values (1);");
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> stat1.execute("insert or rollback into test values (1);"));
        assertThatExceptionOfType(SQLException.class)
                .isThrownBy(() -> conn1.commit())
                .withMessageContaining("no transaction is active");

        stat1.execute("insert into test values (2);");
        conn1.rollback();
        assertThat(count()).isEqualTo(0);
    }

    @Test
    public void failedCommitKeepsTheTransactionOpen() throws SQLException {
        stat1.execute("pragma foreign_keys = on;");
        stat1.execute("create table parent (id integer primary key);");
        stat1.execute("create table test (p references parent deferrable initially deferred);");
        conn1.setAutoCommit(false);
        stat1.execute("insert into test values (1);");
        assertThatExceptionOfType(SQLException.class).isThrownBy(() -> conn1.commit());

        conn1.rollback();
        assertThat(count()).isEqualTo(0);
    }
}
