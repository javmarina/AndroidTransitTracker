package com.javmarina.gtfs.internal

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import java.io.Closeable
import java.io.File

/**
 * Minimal internal SQLite wrapper allowing `:gtfs` production code to run directly on Android's
 * built-in [SQLiteDatabase] (zero extra dependencies) while JVM unit tests can plug in sqlite-jdbc.
 */
internal interface SqlDatabase : Closeable {
    fun execSQL(sql: String)
    fun compileStatement(sql: String): SqlStatement
    fun rawQuery(sql: String, args: Array<String>? = null): SqlCursor
    fun <T> inTransaction(block: () -> T): T
}

internal interface SqlStatement : Closeable {
    fun clearBindings()
    fun bindNull(index: Int)
    fun bindLong(index: Int, value: Long)
    fun bindDouble(index: Int, value: Double)
    fun bindString(index: Int, value: String)
    fun execute()
}

internal interface SqlCursor : Closeable {
    fun moveToNext(): Boolean
    fun isNull(columnIndex: Int): Boolean
    fun getInt(columnIndex: Int): Int
    fun getLong(columnIndex: Int): Long
    fun getDouble(columnIndex: Int): Double
    fun getString(columnIndex: Int): String?
}

internal fun interface SqlDatabaseOpener {
    fun open(file: File, readOnly: Boolean): SqlDatabase
}

/**
 * Production Android SQLite implementation backed by [android.database.sqlite.SQLiteDatabase].
 */
internal class AndroidSqlDatabase(
    private val db: SQLiteDatabase
) : SqlDatabase {

    override fun execSQL(sql: String) {
        if (sql.trimStart().startsWith("PRAGMA", ignoreCase = true)) {
            db.rawQuery(sql, null).use { it.moveToNext() }
        } else {
            db.execSQL(sql)
        }
    }

    override fun compileStatement(sql: String): SqlStatement {
        return AndroidSqlStatement(db.compileStatement(sql))
    }

    override fun rawQuery(sql: String, args: Array<String>?): SqlCursor {
        return AndroidSqlCursor(db.rawQuery(sql, args))
    }

    override fun <T> inTransaction(block: () -> T): T {
        db.beginTransactionNonExclusive()
        try {
            val result = block()
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    override fun close() {
        if (db.isOpen) {
            db.close()
        }
    }

    private class AndroidSqlStatement(private val stmt: SQLiteStatement) : SqlStatement {
        override fun clearBindings() = stmt.clearBindings()
        override fun bindNull(index: Int) = stmt.bindNull(index)
        override fun bindLong(index: Int, value: Long) = stmt.bindLong(index, value)
        override fun bindDouble(index: Int, value: Double) = stmt.bindDouble(index, value)
        override fun bindString(index: Int, value: String) = stmt.bindString(index, value)
        override fun execute() {
            stmt.execute()
        }

        override fun close() = stmt.close()
    }

    private class AndroidSqlCursor(private val cursor: Cursor) : SqlCursor {
        override fun moveToNext(): Boolean = cursor.moveToNext()
        override fun isNull(columnIndex: Int): Boolean = cursor.isNull(columnIndex)
        override fun getInt(columnIndex: Int): Int = cursor.getInt(columnIndex)
        override fun getLong(columnIndex: Int): Long = cursor.getLong(columnIndex)
        override fun getDouble(columnIndex: Int): Double = cursor.getDouble(columnIndex)
        override fun getString(columnIndex: Int): String? = cursor.getString(columnIndex)
        override fun close() = cursor.close()
    }

    companion object {
        val OPENER: SqlDatabaseOpener = SqlDatabaseOpener { file, readOnly ->
            val flags = if (readOnly) {
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            } else {
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            }
            AndroidSqlDatabase(SQLiteDatabase.openDatabase(file.absolutePath, null, flags))
        }
    }
}
