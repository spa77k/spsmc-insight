package dev.spa.insight.export;

import dev.spa.insight.util.Json;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Map;

/**
 * 1行1レコードのJSONL書き出し。AIにそのまま流し込めるよう、行の順序は書いた順のままにする。
 */
public class JsonLines implements Closeable {

    private final BufferedWriter writer;

    public JsonLines(File file) throws IOException {
        this.writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8);
    }

    public void write(Map<String, Object> row) throws IOException {
        writer.write(Json.write(row));
        writer.newLine();
    }

    @Override
    public void close() throws IOException {
        writer.close();
    }
}
