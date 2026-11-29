package com.javmarina.gtfs

import com.javmarina.gtfs.internal.SqlCursor
import com.javmarina.gtfs.internal.SqlDatabase
import com.javmarina.gtfs.internal.SqlDatabaseOpener
import com.javmarina.gtfs.internal.SqlStatement
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import java.util.Properties

/**
 * JVM test-only [SqlDatabase] implementation backed by xerial sqlite-jdbc, allowing full
 * end-to-end SQLite import & query tests in plain `./gradlew test` without an Android emulator.
 */
internal class JdbcSqlDatabase(
    private val connection: Connection
) : SqlDatabase {

    override fun execSQL(sql: String) {
        connection.createStatement().use { stmt ->
            stmt.execute(sql)
        }
    }

    override fun compileStatement(sql: String): SqlStatement {
        return JdbcSqlStatement(connection.prepareStatement(sql))
    }

    override fun rawQuery(sql: String, args: Array<String>?): SqlCursor {
        val ps = connection.prepareStatement(sql)
        if (args != null) {
            for (i in args.indices) {
                ps.setString(i + 1, args[i])
            }
        }
        val rs = ps.executeQuery()
        return JdbcSqlCursor(ps, rs)
    }

    override fun <T> inTransaction(block: () -> T): T {
        val prevAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (t: Throwable) {
            try {
                connection.rollback()
            } catch (_: Exception) {
            }
            throw t
        } finally {
            connection.autoCommit = prevAutoCommit
        }
    }

    override fun close() {
        if (!connection.isClosed) {
            connection.close()
        }
    }

    private class JdbcSqlStatement(private val ps: PreparedStatement) : SqlStatement {
        override fun clearBindings() = ps.clearParameters()
        override fun bindNull(index: Int) = ps.setNull(index, Types.NULL)
        override fun bindLong(index: Int, value: Long) = ps.setLong(index, value)
        override fun bindDouble(index: Int, value: Double) = ps.setDouble(index, value)
        override fun bindString(index: Int, value: String) = ps.setString(index, value)
        override fun execute() {
            ps.executeUpdate()
        }

        override fun close() = ps.close()
    }

    private class JdbcSqlCursor(
        private val ps: PreparedStatement,
        private val rs: ResultSet
    ) : SqlCursor {
        override fun moveToNext(): Boolean = rs.next()
        override fun isNull(columnIndex: Int): Boolean = rs.getObject(columnIndex + 1) == null
        override fun getInt(columnIndex: Int): Int = rs.getInt(columnIndex + 1)
        override fun getLong(columnIndex: Int): Long = rs.getLong(columnIndex + 1)
        override fun getDouble(columnIndex: Int): Double = rs.getDouble(columnIndex + 1)
        override fun getString(columnIndex: Int): String? = rs.getString(columnIndex + 1)
        override fun close() {
            rs.close()
            ps.close()
        }
    }

    companion object {
        val OPENER: SqlDatabaseOpener = SqlDatabaseOpener { file: File, readOnly: Boolean ->
            val props = Properties()
            if (readOnly) {
                props.setProperty("open_mode", "1") // SQLITE_OPEN_READONLY
            }
            val conn = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", props)
            JdbcSqlDatabase(conn)
        }
    }
}
