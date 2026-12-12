package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class NameMatchPolicyTest {
    private fun verdict(first: String?, vararg passengers: String?) =
        NameMatchPolicy.verdict(first, passengers.toList())

    @Test fun matchIsCaseInsensitive() =
        assertEquals(NameMatchVerdict.MATCH, verdict("anna", "ANNA KOWALSKA"))

    @Test fun diacriticsAreFolded() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Zoe", "Zoë Quinn"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Łukasz", "LUKASZ Nowak"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Zoë", "Zoe Quinn"))
    }

    @Test fun decomposedAccentsMatchPrecomposed() =
        assertEquals(NameMatchVerdict.MATCH, verdict("Zoe", "Zoë Quinn"))

    @Test fun missingNameIsNoName() {
        assertEquals(NameMatchVerdict.NO_NAME, verdict(null, "Anna Kowalska"))
        assertEquals(NameMatchVerdict.NO_NAME, verdict("   ", "Anna Kowalska"))
        assertEquals(NameMatchVerdict.NO_NAME, verdict("Anna"))
        assertEquals(NameMatchVerdict.NO_NAME, verdict("Anna", null, "  "))
    }

    @Test fun wholeWordNotSubstring() {
        assertEquals(NameMatchVerdict.OTHER_NAME, verdict("Ana", "Anastasia Petrova"))
        assertEquals(NameMatchVerdict.OTHER_NAME, verdict("Ann", "Joanna Smith"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Ana", "Maria Ana Lopez"))
    }

    @Test fun invisibleAndCombiningCharactersDoNotSplitWords() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Anna", "An­na Kowalska"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Anna", "An​na Kowalska"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Anna", "﻿Anna Kowalska"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Anna", "A᷀nna Kowalska"))
    }

    @Test fun extraLettersFold() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Thor", "Þor Synthetic"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Guðrún", "GUDRUN Test"))
    }

    @Test fun hyphenAndApostropheSplitWords() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Luc", "Jean-Luc Synthetic"))
        assertEquals(NameMatchVerdict.MATCH, verdict("Brien", "Sean O'Brien"))
    }

    @Test fun multiWordFirstNameNeedsContiguousWords() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Mary Ann", "Mary Ann Test"))
        assertEquals(NameMatchVerdict.OTHER_NAME, verdict("Mary Ann", "Ann Mary Test"))
    }

    @Test fun multiPersonBookingMatchesAnyPassenger() {
        assertEquals(NameMatchVerdict.MATCH, verdict("Piotr", "Anna Kowalska", "Piotr Kowalski"))
        assertEquals(NameMatchVerdict.OTHER_NAME, verdict("Piotr", "Anna Kowalska", "Jan Kowalski"))
        assertEquals(NameMatchVerdict.OTHER_NAME, verdict("Piotr", null, "Jan Kowalski"))
    }

    @Test fun verdictIsStableAndOrderIndependent() {
        val passengers = listOf("Anna Kowalska", "Piotr Kowalski")
        val first = NameMatchPolicy.verdict("Piotr", passengers)
        repeat(3) { assertEquals(first, NameMatchPolicy.verdict("Piotr", passengers)) }
        assertEquals(first, NameMatchPolicy.verdict("Piotr", passengers.reversed()))
    }
}
