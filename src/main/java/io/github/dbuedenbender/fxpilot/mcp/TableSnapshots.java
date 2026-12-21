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
package io.github.dbuedenbender.fxpilot.mcp;

import io.github.dbuedenbender.fxpilot.internal.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code fx_table action=rows snapshot=<name>} and {@code action=diff}: keep the cells of a table and later report
 * which rows were added, removed or changed. This answers "what did my action do to the table?" in one call
 * instead of the agent comparing two long row lists itself.
 */
final class TableSnapshots {

    static final String DEFAULT_SNAPSHOT = "default";

    /** Upper bound the endpoint accepts for one tableRows read. */
    static final int MAX_ROWS = 5000;

    /** Snapshots per endpoint and name; they live as long as the MCP server. */
    private static final Map<String, Snapshot> SNAPSHOTS = new ConcurrentHashMap<>();

    private TableSnapshots() {
    }

    static final class Snapshot {
        final List<String> columns;
        final List<List<String>> cells;
        /** Model values instead of the shown text; a diff reads the table the same way. */
        final boolean raw;

        Snapshot(List<String> columns, List<List<String>> cells) {
            this(columns, cells, false);
        }

        Snapshot(List<String> columns, List<List<String>> cells, boolean raw) {
            this.columns = columns;
            this.cells = cells;
            this.raw = raw;
        }
    }

    /**
     * action=rows with snapshot=<name>: reads the rows like rows, keeps their cells and answers as usual. When the
     * shown text of a large table takes too long to read (TABLE_TOO_SLOW), the snapshot keeps the model values
     * instead and says so ({@code raw=true} and a warning); the later diff then compares model values as well.
     */
    static Map<String, Object> snapshot(Map<String, Object> a, String base) throws Exception {
        boolean raw = Boolean.TRUE.equals(a.get("raw"));
        boolean fellBack = false;
        Map<String, Object> result;
        try {
            result = readCells(a, raw, base);
        } catch (HttpFailure e) {
            if (raw || !"TABLE_TOO_SLOW".equals(e.code)) {
                throw e;
            }
            raw = true;
            fellBack = true;
            result = readCells(a, true, base);
        }
        if (Boolean.TRUE.equals(result.get("isError"))) {
            return result;
        }
        Map<String, Object> rows = parse(result);
        SNAPSHOTS.put(key(a, base), new Snapshot(strings(rows.get("columns")), cellRows(rows.get("cells")), raw));
        if (!Boolean.TRUE.equals(a.get("cells"))) {
            rows.remove("cells");
        }
        rows.put("snapshot", snapshotName(a));
        if (fellBack) {
            rows.put("raw", true);
            rows.put("warning", "the table is too large to read the shown text in time: rows and snapshot hold the"
                    + " model values, and the diff compares model values");
        }
        return Results.text(Json.write(rows));
    }

    /**
     * action=diff: reads the rows again and compares them with the snapshot. With {@code key} (a column header)
     * rows are matched by that column, so rows the application re-sorted count as unchanged; without it, by index.
     */
    static Map<String, Object> diff(Map<String, Object> a, String base) throws Exception {
        Snapshot before = SNAPSHOTS.get(key(a, base));
        if (before == null) {
            throw new ToolError("No snapshot '" + snapshotName(a) + "'; call fx_table action=rows snapshot="
                    + snapshotName(a) + " first");
        }
        // the same reading as the snapshot: shown text or model values, never one compared with the other
        Map<String, Object> result = readCells(a, before.raw, base);
        if (Boolean.TRUE.equals(result.get("isError"))) {
            return result;
        }
        Map<String, Object> rows = parse(result);
        Snapshot after = new Snapshot(strings(rows.get("columns")), cellRows(rows.get("cells")), before.raw);
        Map<String, Object> out = compare(before, after, Results.str(a.get("key")), snapshotName(a));
        if (Boolean.FALSE.equals(rows.get("complete"))) {
            out.put("warning", "only rows " + rows.get("from") + ".." + rows.get("to") + " of " + rows.get("rowCount")
                    + " were compared");
        }
        return Results.text(Json.write(out));
    }

    static Map<String, Object> compare(Snapshot before, Snapshot after, String keyColumn, String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("snapshot", name);
        out.put("rowsBefore", before.cells.size());
        out.put("rowsAfter", after.cells.size());
        if (!before.columns.equals(after.columns)) {
            out.put("columnsBefore", before.columns);
            out.put("columnsChanged", true);
        }
        List<Object> added = new ArrayList<>();
        List<Object> removed = new ArrayList<>();
        List<Object> changed = new ArrayList<>();
        int unchanged = 0;
        if (keyColumn != null && !keyColumn.isBlank()) {
            int k = after.columns.indexOf(keyColumn);
            int kBefore = before.columns.indexOf(keyColumn);
            if (k < 0 || kBefore < 0) {
                throw new ToolError("No column '" + keyColumn + "' (key must be a header text). Columns: " + after.columns);
            }
            out.put("key", keyColumn);
            Map<String, List<String>> old = byKey(before.cells, kBefore, out);
            Map<String, List<String>> now = byKey(after.cells, k, out);
            for (Map.Entry<String, List<String>> e : now.entrySet()) {
                List<String> was = old.get(e.getKey());
                if (was == null) {
                    added.add(row("key", e.getKey(), e.getValue(), after.columns));
                } else if (!was.equals(e.getValue())) {
                    changed.add(change("key", e.getKey(), was, e.getValue(), after.columns));
                } else {
                    unchanged++;
                }
            }
            for (Map.Entry<String, List<String>> e : old.entrySet()) {
                if (!now.containsKey(e.getKey())) {
                    removed.add(row("key", e.getKey(), e.getValue(), before.columns));
                }
            }
        } else {
            int n = Math.max(before.cells.size(), after.cells.size());
            for (int i = 0; i < n; i++) {
                List<String> was = i < before.cells.size() ? before.cells.get(i) : null;
                List<String> is = i < after.cells.size() ? after.cells.get(i) : null;
                if (was == null) {
                    added.add(row("index", i, is, after.columns));
                } else if (is == null) {
                    removed.add(row("index", i, was, before.columns));
                } else if (!was.equals(is)) {
                    changed.add(change("index", i, was, is, after.columns));
                } else {
                    unchanged++;
                }
            }
        }
        out.put("added", added);
        out.put("removed", removed);
        out.put("changed", changed);
        out.put("unchanged", unchanged);
        return out;
    }

    private static Map<String, List<String>> byKey(List<List<String>> cells, int column, Map<String, Object> out) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (List<String> r : cells) {
            String k = column < r.size() ? r.get(column) : "";
            if (m.put(k, r) != null) {
                out.put("warning", "key values are not unique; rows with the same key are compared only once");
            }
        }
        return m;
    }

    private static Map<String, Object> row(String idName, Object id, List<String> cells, List<String> columns) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(idName, id);
        m.put("cells", label(cells, columns));
        return m;
    }

    private static Map<String, Object> change(String idName, Object id, List<String> was, List<String> is,
            List<String> columns) {
        Map<String, Object> cells = new LinkedHashMap<>();
        for (int c = 0; c < Math.max(was.size(), is.size()); c++) {
            String before = c < was.size() ? was.get(c) : null;
            String after = c < is.size() ? is.get(c) : null;
            if (before == null ? after != null : !before.equals(after)) {
                Map<String, Object> pair = new LinkedHashMap<>();
                pair.put("before", before);
                pair.put("after", after);
                cells.put(c < columns.size() ? columns.get(c) : String.valueOf(c), pair);
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(idName, id);
        m.put("cells", cells);
        return m;
    }

    private static Map<String, Object> label(List<String> cells, List<String> columns) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int c = 0; c < cells.size(); c++) {
            m.put(c < columns.size() ? columns.get(c) : String.valueOf(c), cells.get(c));
        }
        return m;
    }

    /** The whole table (up to MAX_ROWS) with cells; from/to/where would make the comparison meaningless. */
    private static Map<String, Object> readCells(Map<String, Object> a, boolean raw, String base) throws Exception {
        Map<String, Object> args = ToolHandlers.pick(a, "selector", "within", "nth", "port");
        args.put("raw", raw);
        args.put("cells", true);
        args.put("limit", MAX_ROWS);
        return ToolHandlers.exec("tableRows", args, base);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(Map<String, Object> result) {
        Object parsed = Json.parse(Results.textOf(result));
        if (!(parsed instanceof Map)) {
            throw new ToolError("Unexpected answer from the endpoint: " + Results.textOf(result));
        }
        return new LinkedHashMap<>((Map<String, Object>) parsed);
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List) {
            for (Object v : (List<?>) o) {
                out.add(v == null ? "" : String.valueOf(v));
            }
        }
        return out;
    }

    private static List<List<String>> cellRows(Object o) {
        if (!(o instanceof List)) {
            throw new ToolError("The endpoint returned no cells; the application runs an FxPilot older than 1.2.0");
        }
        List<List<String>> out = new ArrayList<>();
        for (Object r : (List<?>) o) {
            out.add(strings(r));
        }
        return out;
    }

    private static String snapshotName(Map<String, Object> a) {
        String name = Results.str(a.get("snapshot"));
        return name == null || name.isBlank() ? DEFAULT_SNAPSHOT : name.trim();
    }

    private static String key(Map<String, Object> a, String base) {
        return base + "|" + snapshotName(a);
    }

    /** For tests. */
    static void clear() {
        SNAPSHOTS.clear();
    }
}
