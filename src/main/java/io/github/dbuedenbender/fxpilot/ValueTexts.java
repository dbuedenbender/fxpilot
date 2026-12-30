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

import javafx.beans.value.ObservableBooleanValue;
import javafx.beans.value.ObservableNumberValue;
import javafx.beans.value.ObservableStringValue;
import javafx.beans.value.ObservableValue;
import javafx.scene.control.ComboBox;
import javafx.scene.control.IndexedCell;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.control.cell.CheckBoxTreeTableCell;
import javafx.util.StringConverter;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.function.Supplier;

/**
 * Turns the text of a request into the value a typed table column or an editable ComboBox holds. Generics are
 * erased, so a String would otherwise end up in e.g. an {@code ObjectProperty<Integer>} without any error.
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class ValueTexts {

    private ValueTexts() {
    }

    /**
     * The value a cell editor would commit for {@code text}: an entry of the cell's choice list, the result of the
     * cell's string converter, or {@code text} parsed as the type of the column.
     *
     * @param cell       a cell of the column's cell factory, or null
     * @param observable what the cell value factory returned, or null
     * @param type       type of the column's values, null if unknown
     */
    static Object cellValue(IndexedCell<?> cell, ObservableValue<?> observable, Supplier<Class<?>> type,
            String text, String column) {
        String what = "column '" + column + "'";
        StringConverter converter = cell instanceof CheckBoxTableCell || cell instanceof CheckBoxTreeTableCell ? null
                : (StringConverter) property(cell, "getConverter", StringConverter.class);
        List<?> choices = (List<?>) property(cell, "getItems", List.class);
        Class<?> known = observable instanceof ObservableStringValue ? String.class : type.get();
        if (choices != null) {
            for (Object choice : choices) {
                if (choice != null && (text.equals(choice.toString()) || text.equals(shown(converter, choice)))) {
                    return choice;
                }
            }
            if (known == null) {
                known = firstType(choices);
            }
        }
        Object value = convert(converter, known, text, what);
        if (value == null && (observable instanceof ObservableNumberValue || observable instanceof ObservableBooleanValue)) {
            throw invalid(text, what, "the column cannot be empty");
        }
        return value;
    }

    /** The value an editable ComboBox takes for a text that is none of its entries. */
    static Object comboValue(ComboBox<?> combo, String text) {
        Class<?> type = firstType(combo.getItems());
        if (type == null && combo.getValue() != null) {
            type = combo.getValue().getClass();
        }
        if (type == null && isPassThrough(combo.getConverter())) {
            return text;
        }
        return convert(combo.getConverter(), type, text, "the ComboBox");
    }

    private static Object convert(StringConverter converter, Class<?> type, String text, String what) {
        if (converter != null) {
            Object value;
            try {
                value = converter.fromString(text);
            } catch (RuntimeException e) {
                throw invalid(text, what, String.valueOf(e.getMessage()));
            }
            if (value == null && !text.isBlank()) {
                throw invalid(text, what, "its converter does not know this text");
            }
            // JavaFX's default converters hand the text through unchecked, whatever type the control holds
            boolean unchecked = value instanceof String
                    && (type == null ? isPassThrough(converter) : type != String.class);
            if (!unchecked) {
                return value;
            }
        }
        if (type == null) {
            throw invalid(text, what, "its value type is unknown (no value and no string converter); use the cell editor");
        }
        return parse(type, text, what);
    }

    /** The built-in converter of ComboBox and of the choice cells, whose fromString is an unchecked cast. */
    private static boolean isPassThrough(StringConverter converter) {
        return converter == null || converter.getClass().getName().startsWith("javafx.scene.control.");
    }

    private static Object parse(Class<?> type, String text, String what) {
        if (type == String.class) {
            return text;
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return null;
        }
        try {
            if (type == Integer.class) {
                return Integer.valueOf(t);
            } else if (type == Long.class) {
                return Long.valueOf(t);
            } else if (type == Short.class) {
                return Short.valueOf(t);
            } else if (type == Byte.class) {
                return Byte.valueOf(t);
            } else if (type == Double.class) {
                return Params.finite(t);
            } else if (type == Float.class) {
                float f = (float) Params.finite(t);
                if (Float.isInfinite(f)) {
                    throw invalid(text, what, "out of range for Float");
                }
                return f;
            } else if (type == BigDecimal.class) {
                return new BigDecimal(t);
            } else if (type == BigInteger.class) {
                return new BigInteger(t);
            } else if (type == Boolean.class) {
                return Params.boolValue("value", t);
            } else if (type == Character.class && text.length() == 1) {
                return text.charAt(0);
            } else if (Enum.class.isAssignableFrom(type)) {
                // a constant with a body has its own class below the enum
                Class<?> declaring = type.isEnum() ? type : type.getSuperclass();
                for (Object constant : declaring.getEnumConstants()) {
                    if (t.equals(((Enum<?>) constant).name()) || t.equals(constant.toString())) {
                        return constant;
                    }
                }
                throw invalid(text, what, "expected one of " + TableInfo.items(List.of(declaring.getEnumConstants())));
            } else if (type.getName().startsWith("java.time.")) {
                Method parse = type.getMethod("parse", CharSequence.class);
                if (Modifier.isStatic(parse.getModifiers())) {
                    return parse.invoke(null, t);
                }
            }
        } catch (NumberFormatException e) {
            throw invalid(text, what, "not a valid " + type.getSimpleName());
        } catch (InvocationTargetException e) {
            throw invalid(text, what, "not a valid " + type.getSimpleName() + " (ISO format)");
        } catch (ReflectiveOperationException e) {
            // no parse method: unsupported, see below
        } catch (FxPilotException e) {
            throw Codes.INVALID_VALUE.equals(e.code) ? e : invalid(text, what, "not a valid " + type.getSimpleName());
        }
        throw invalid(text, what, "it holds " + type.getSimpleName() + " values and has no string converter");
    }

    private static FxPilotException invalid(String text, String what, String reason) {
        return new FxPilotException(400, Codes.INVALID_VALUE, "'" + text + "' is not a valid value for " + what + ": " + reason);
    }

    static Class<?> firstType(List<?> values) {
        if (values != null) {
            for (Object value : values) {
                if (value != null) {
                    return value.getClass();
                }
            }
        }
        return null;
    }

    private static String shown(StringConverter converter, Object value) {
        try {
            return converter == null ? null : converter.toString(value);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A public getter of the editable cell classes, which share no common type for it. */
    private static Object property(IndexedCell<?> cell, String getter, Class<?> type) {
        if (cell == null) {
            return null;
        }
        try {
            Method m = cell.getClass().getMethod(getter);
            return type.isAssignableFrom(m.getReturnType()) ? m.invoke(cell) : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }
}
