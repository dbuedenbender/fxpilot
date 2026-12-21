/*
 * Copyright 2026 FxPilot contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.dbuedenbender.fxpilot;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TableGridTest {

    private static TableGrid.Grid grid() {
        return new TableGrid.Grid() {
            @Override
            public List<String> columns() {
                return List.of("Order", "State");
            }

            @Override
            public int rowCount() {
                return 2;
            }

            @Override
            public String cell(int row, int column) {
                return row == 0
                        ? (column == 0 ? "4711" : "Open")
                        : (column == 0 ? "4712" : "Closed");
            }
        };
    }

    @Test
    void conditionsMatchTrimmedCellsByColumnName() {
        TableGrid.Grid grid = grid();
        List<TableGrid.Condition> conditions = TableGrid.conditions(grid, "State=Open; Order=4711 ");
        assertTrue(TableGrid.matches(grid, 0, conditions, false));
        assertFalse(TableGrid.matches(grid, 1, conditions, false));
        assertEquals(List.of("4711", "Open"), grid.cells(0));
    }

    @Test
    void conditionsRejectUnknownColumnsAndEmptyConditions() {
        TableGrid.Grid grid = grid();
        FxPilotException column = assertThrows(FxPilotException.class,
                () -> TableGrid.conditions(grid, "Missing=1"));
        assertTrue(column.getMessage().contains("Columns: [Order, State]"));
        assertThrows(FxPilotException.class, () -> TableGrid.conditions(grid, "State"));
        assertThrows(FxPilotException.class, () -> TableGrid.conditions(grid, " ; "));
    }
}
