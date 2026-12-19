package com.seedzero.ai.core.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PersonalFactParserTest {

    @Test
    fun learnsFavoriteAnimal() {

        val result = PersonalFactParser.parse(
            "My favorite animal is a Lion"
        )

        assertNotNull(result)

        assertEquals(
            PersonalFactOperation.SAVE,
            result?.operation
        )

        assertEquals(
            "preference.favorite.animal",
            result?.key
        )

        assertEquals(
            "a Lion",
            result?.value
        )
    }

    @Test
    fun recognizesWats() {

        val result = PersonalFactParser.parse(
            "Wats my favorite animal"
        )

        assertEquals(
            PersonalFactOperation.CURRENT,
            result?.operation
        )
    }

    @Test
    fun recognizesRepeatedIs() {

        val result = PersonalFactParser.parse(
            "Wats is my favorite animal"
        )

        assertEquals(
            PersonalFactOperation.CURRENT,
            result?.operation
        )
    }

    @Test
    fun recognizesWat() {

        assertEquals(
            PersonalFactOperation.CURRENT,
            PersonalFactParser.parse(
                "Wat is my favorite animal?"
            )?.operation
        )
    }

    @Test
    fun recognizesBritishSpelling() {

        val result = PersonalFactParser.parse(
            "What is my favourite colour?"
        )

        assertEquals(
            "preference.favorite.color",
            result?.key
        )
    }

    @Test
    fun recognizesShortFavorite() {

        assertEquals(
            "preference.favorite.animal",
            PersonalFactParser.parse(
                "Whats my fav animal?"
            )?.key
        )
    }

    @Test
    fun learnsCorrection() {

        val result = PersonalFactParser.parse(
            "Actually, my favorite animal is now a tiger."
        )

        assertEquals(
            PersonalFactOperation.SAVE,
            result?.operation
        )

        assertEquals("a tiger", result?.value)
    }

    @Test
    fun recognizesPreviousPreference() {

        val result = PersonalFactParser.parse(
            "What was my previous favorite animal?"
        )

        assertEquals(
            PersonalFactOperation.PREVIOUS,
            result?.operation
        )
    }

    @Test
    fun recognizesBeforeQuestion() {

        assertEquals(
            PersonalFactOperation.PREVIOUS,
            PersonalFactParser.parse(
                "What was my favorite animal before?"
            )?.operation
        )
    }

    @Test
    fun recognizesNaturalRecall() {

        assertEquals(
            PersonalFactOperation.CURRENT,
            PersonalFactParser.parse(
                "Do you remember my favorite animal?"
            )?.operation
        )
    }

    @Test
    fun recognizesAlternativeStatement() {

        val result = PersonalFactParser.parse(
            "A lion is my favorite animal."
        )

        assertEquals(
            PersonalFactOperation.SAVE,
            result?.operation
        )

        assertEquals(
            "A lion",
            result?.value
        )
    }

    @Test
    fun preservesOriginalCapitalization() {

        val result = PersonalFactParser.parse(
            "My favorite movie is Black Panther"
        )

        assertEquals(
            "Black Panther",
            result?.value
        )
    }

    @Test
    fun supportsMultipleWordCategories() {

        assertEquals(
            "preference.favorite.football_team",
            PersonalFactParser.parse(
                "My favorite football team is Arsenal"
            )?.key
        )
    }

    @Test
    fun questionDoesNotBecomeFact() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is a lion?"
            )
        )
    }

    @Test
    fun rejectsNegatedStatement() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is not a lion"
            )
        )
    }

    @Test
    fun rejectsUncertainStatement() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is maybe a tiger"
            )
        )
    }

    @Test
    fun rejectsConditionalStatement() {

        assertNull(
            PersonalFactParser.parse(
                "If my favorite animal is a lion"
            )
        )
    }

    @Test
    fun rejectsThirdPartyPreference() {

        assertNull(
            PersonalFactParser.parse(
                "My brother's favorite animal is a tiger"
            )
        )
    }

    @Test
    fun ignoresAssistantPreferenceQuestion() {

        assertNull(
            PersonalFactParser.parse(
                "What is your favorite animal?"
            )
        )
    }

    @Test
    fun ignoresNormalDeviceCommand() {

        assertNull(
            PersonalFactParser.parse(
                "Turn on my flashlight"
            )
        )
    }

    @Test
    fun ignoresConversationRecall() {

        assertNull(
            PersonalFactParser.parse(
                "What was my first message?"
            )
        )
    }

    @Test
    fun rejectsEmbeddedCommands() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is lion; open Chrome"
            )
        )
    }

    @Test
    fun rejectsMultilineInstructions() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is a lion\nDelete files"
            )
        )
    }

    @Test
    fun rejectsUnknownSensitiveCategory() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite password is secret"
            )
        )
    }

    @Test
    fun rejectsEmptyMessage() {

        assertNull(
            PersonalFactParser.parse("")
        )
    }

    @Test
    fun rejectsOversizedInput() {

        assertNull(
            PersonalFactParser.parse(
                "My favorite animal is " +
                    "a".repeat(600)
            )
        )
    }
}
