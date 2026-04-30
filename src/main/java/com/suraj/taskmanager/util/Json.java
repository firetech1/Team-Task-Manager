package com.suraj.taskmanager.util;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class Json {
    private Json() {
    }

    public static Object parse(String raw) {
        return new Parser(raw).parse();
    }

    public static String stringify(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            return quote(text);
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder builder = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(quote(entry.getKey().toString())).append(':').append(stringify(entry.getValue()));
            }
            return builder.append('}').toString();
        }
        if (value instanceof Iterable<?> iterable) {
            StringBuilder builder = new StringBuilder("[");
            boolean first = true;
            for (Object item : iterable) {
                if (!first) {
                    builder.append(',');
                }
                first = false;
                builder.append(stringify(item));
            }
            return builder.append(']').toString();
        }
        return quote(value.toString());
    }

    private static String quote(String text) {
        StringBuilder builder = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            switch (ch) {
                case '"' -> builder.append("\\\"");
                case '\\' -> builder.append("\\\\");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                default -> builder.append(ch);
            }
        }
        return builder.append('"').toString();
    }

    private static final class Parser {
        private final String raw;
        private int index;

        private Parser(String raw) {
            this.raw = raw;
        }

        private Object parse() {
            Object value = readValue();
            skipWhitespace();
            if (index != raw.length()) {
                throw new IllegalArgumentException("Invalid JSON");
            }
            return value;
        }

        private Object readValue() {
            skipWhitespace();
            if (index >= raw.length()) {
                throw new IllegalArgumentException("Unexpected JSON end");
            }
            char ch = raw.charAt(index);
            if (ch == '"') {
                return readString();
            }
            if (ch == '{') {
                return readObject();
            }
            if (ch == '[') {
                return readArray();
            }
            if (raw.startsWith("true", index)) {
                index += 4;
                return true;
            }
            if (raw.startsWith("false", index)) {
                index += 5;
                return false;
            }
            if (raw.startsWith("null", index)) {
                index += 4;
                return null;
            }
            return readNumber();
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            index++;
            skipWhitespace();
            if (peek('}')) {
                index++;
                return map;
            }
            while (true) {
                String key = readString();
                skipWhitespace();
                expect(':');
                map.put(key, readValue());
                skipWhitespace();
                if (peek('}')) {
                    index++;
                    return map;
                }
                expect(',');
                skipWhitespace();
            }
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            index++;
            skipWhitespace();
            if (peek(']')) {
                index++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                if (peek(']')) {
                    index++;
                    return list;
                }
                expect(',');
            }
        }

        private String readString() {
            expect('"');
            StringBuilder builder = new StringBuilder();
            while (index < raw.length()) {
                char ch = raw.charAt(index++);
                if (ch == '"') {
                    return builder.toString();
                }
                if (ch == '\\') {
                    if (index >= raw.length()) {
                        throw new IllegalArgumentException("Invalid escape");
                    }
                    char escaped = raw.charAt(index++);
                    switch (escaped) {
                        case '"' -> builder.append('"');
                        case '\\' -> builder.append('\\');
                        case '/' -> builder.append('/');
                        case 'b' -> builder.append('\b');
                        case 'f' -> builder.append('\f');
                        case 'n' -> builder.append('\n');
                        case 'r' -> builder.append('\r');
                        case 't' -> builder.append('\t');
                        case 'u' -> {
                            String hex = raw.substring(index, index + 4);
                            builder.append((char) Integer.parseInt(hex, 16));
                            index += 4;
                        }
                        default -> throw new IllegalArgumentException("Invalid escape");
                    }
                } else {
                    builder.append(ch);
                }
            }
            throw new IllegalArgumentException("Unclosed string");
        }

        private Number readNumber() {
            int start = index;
            while (index < raw.length() && "-0123456789.eE+".indexOf(raw.charAt(index)) >= 0) {
                index++;
            }
            String number = raw.substring(start, index);
            if (number.isBlank()) {
                throw new IllegalArgumentException("Invalid JSON value");
            }
            if (number.contains(".") || number.contains("e") || number.contains("E")) {
                return Double.parseDouble(number);
            }
            return Long.parseLong(number);
        }

        private boolean peek(char expected) {
            return index < raw.length() && raw.charAt(index) == expected;
        }

        private void expect(char expected) {
            if (!peek(expected)) {
                throw new IllegalArgumentException("Expected '" + expected + "'");
            }
            index++;
        }

        private void skipWhitespace() {
            while (index < raw.length() && Character.isWhitespace(raw.charAt(index))) {
                index++;
            }
        }
    }
}
