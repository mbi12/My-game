package com.seedzero.ai.core.memory

import android.database.sqlite.SQLiteDatabase

object LifelongMemorySchema {

    const val TABLE = "seed_personal_facts"

    fun create(db: SQLiteDatabase) {

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS seed_personal_facts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                fact_key TEXT NOT NULL,
                label TEXT NOT NULL,
                fact_value TEXT NOT NULL,
                normalized_value TEXT NOT NULL,
                source_type TEXT NOT NULL,
                source_message_id INTEGER,
                source_conversation_id INTEGER,
                original_text TEXT,
                created_at INTEGER NOT NULL,
                confirmed INTEGER NOT NULL DEFAULT 1,
                FOREIGN KEY(source_message_id)
                    REFERENCES messages(id)
                    ON DELETE SET NULL,
                FOREIGN KEY(source_conversation_id)
                    REFERENCES conversations(id)
                    ON DELETE SET NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS
            seed_personal_fact_lookup
            ON seed_personal_facts(
                fact_key,
                confirmed,
                created_at DESC,
                id DESC
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS
            seed_personal_fact_history
            ON seed_personal_facts(
                fact_key,
                normalized_value,
                created_at DESC,
                id DESC
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS
            seed_personal_fact_source
            ON seed_personal_facts(
                source_message_id
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS
            seed_personal_fact_conversation
            ON seed_personal_facts(
                source_conversation_id
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE UNIQUE INDEX IF NOT EXISTS
            seed_personal_fact_once
            ON seed_personal_facts(
                source_message_id,
                fact_key
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS
            seed_fact_remove_deleted_source_text
            BEFORE DELETE ON messages
            BEGIN
                UPDATE seed_personal_facts
                SET original_text=NULL
                WHERE source_message_id=OLD.id;
            END
            """.trimIndent()
        )
    }
}
