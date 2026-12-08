package com.fleetpro.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class CsvTest {

    @Test
    void quotesAndEscapes() {
        String csv = new Csv().row("a,b", "say \"hi\"", "line\nbreak", null, new BigDecimal("12.50"), LocalDate.of(2026, 12, 8))
                .build();
        assertThat(csv).isEqualTo("﻿\"a,b\",\"say \"\"hi\"\"\",\"line\nbreak\",,12.50,2026-12-08\r\n");
    }

    @Test
    void neutralisesSpreadsheetFormulas() {
        assertThat(Csv.cell("=HYPERLINK(\"http://evil\")")).isEqualTo("\"'=HYPERLINK(\"\"http://evil\"\")\"");
        assertThat(Csv.cell("+1")).isEqualTo("'+1");
        assertThat(Csv.cell("-2")).isEqualTo("'-2");
        assertThat(Csv.cell("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        // Numbers we produce ourselves are not altered.
        assertThat(Csv.cell(new BigDecimal("-5.00"))).isEqualTo("-5.00");
        assertThat(Csv.cell(-3)).isEqualTo("-3");
    }
}
