package net.ledok.eden_ld.hub.title;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Bulk grant lists: the title line or file name, uuids with and without dashes, names, comments, bad lines. */
class TitleGrantListTest {

    private static final UUID A = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000001");
    private static final UUID B = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000002");

    @Test
    void titleLineUuidsNamesAndComments() {
        TitleGrantList.Parsed parsed = TitleGrantList.parse("whatever.txt", """
                ﻿# every beta player
                title: beta_autumn_2026
                0f3c1a2b-0000-4000-8000-000000000001  Le_Dok   # the owner
                0f3c1a2b000040008000000000000002
                Demanis

                0f3c1a2b-0000-4000-8000-000000000001 Le_Dok
                demanis
                """);
        assertEquals("beta_autumn_2026", parsed.titleId());
        assertEquals(List.of(new TitleGrantList.Entry(A, "Le_Dok"), new TitleGrantList.Entry(B, ""),
                new TitleGrantList.Entry(null, "Demanis")), parsed.entries());
        assertEquals(List.of(), parsed.problems());
    }

    @Test
    void titleFromFileName() {
        TitleGrantList.Parsed parsed = TitleGrantList.parse("Base_Contest_Autumn_2026_Entrant.txt", "Kamtoru\nhu__ma0\n");
        assertEquals("base_contest_autumn_2026_entrant", parsed.titleId());
        assertEquals(2, parsed.entries().size());
    }

    @Test
    void badLinesAreReportedAndSkipped() {
        TitleGrantList.Parsed parsed = TitleGrantList.parse("x.txt", """
                title: one
                title: two
                not a name
                this-name-is-far-too-long-for-minecraft
                0f3c1a2b-0000-4000-8000-00000000000Z
                Steve
                """);
        assertEquals("one", parsed.titleId());
        assertEquals(List.of(new TitleGrantList.Entry(null, "Steve")), parsed.entries());
        assertEquals(4, parsed.problems().size(), parsed.problems().toString());
    }

    @Test
    void uuidForms() {
        assertEquals(A, TitleGrantList.uuid("0f3c1a2b000040008000000000000001"));
        assertEquals(A, TitleGrantList.uuid(" 0f3c1a2b-0000-4000-8000-000000000001 "));
        assertNull(TitleGrantList.uuid("Le_Dok"));
    }
}
