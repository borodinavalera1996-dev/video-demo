package demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

public class App {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Использование: App <input.mp4> <output.mp4>");
            System.exit(1);
        }

        Path input = Path.of(args[0]).toAbsolutePath();
        Path output = Path.of(args[1]).toAbsolutePath();

        JsonNode info = probe(input, Duration.ofSeconds(30));
        String duration = info.path("format").path("duration").asText("unknown");
        String modelTag = args.length >= 3 ? args[2] : "small";
        System.out.println("Длительность (сек): " + duration);

        for (JsonNode stream : info.path("streams")) {
            System.out.printf(
                    "Поток #%d: type=%s, codec=%s, %dx%d%n",
                    stream.path("index").asInt(),
                    stream.path("codec_type").asText(),
                    stream.path("codec_name").asText(),
                    stream.path("width").asInt(0),
                    stream.path("height").asInt(0)
            );
        }

        cutClip(input, output, "00:51:00", "10", Duration.ofMinutes(5));
        System.out.println("Готово: " + output);

        Path wav = output.resolveSibling("audio.wav");
        try {
            extractWav(input, wav, Duration.ofMinutes(2));
            JsonNode transcript = runStt(wav, modelTag, Duration.ofMinutes(10));
            System.out.println("Язык: " + transcript.path("lang").asText("unknown"));
            for (JsonNode row : transcript.path("rows")) {
                System.out.printf(
                        "[%.2f - %.2f] %s%n",
                        row.path("start").asDouble(),
                        row.path("end").asDouble(),
                        row.path("text").asText()
                );
            }
        } finally {
            Files.deleteIfExists(wav);
        }
    }

    static void extractWav(Path media, Path wavOut, Duration limit) throws IOException, InterruptedException {
        run(List.of("ffmpeg", "-y", "-i", media.toString(), "-vn", "-ac", "1", "-ar", "16000", wavOut.toString()), limit);
    }
    static JsonNode runStt(Path wavFile, String modelTag, Duration limit) throws IOException, InterruptedException {
        String payload = run(List.of("/opt/stt/bin/python", "/app/transcribe.py", wavFile.toString(), modelTag), limit);
        return MAPPER.readTree(payload);
    }

    static JsonNode probe(Path input, Duration timeout) throws IOException, InterruptedException {
        String stdout = run(List.of(
                "ffprobe",
                "-v", "error",
                "-print_format", "json",
                "-show_format",
                "-show_streams",
                input.toString()
        ), timeout);
        return MAPPER.readTree(stdout);
    }

    static void cutClip(Path input, Path output, String start, String durationSec, Duration timeout)
            throws IOException, InterruptedException {
        run(List.of(
                "ffmpeg",
                "-y",
                "-ss", start,
                "-i", input.toString(),
                "-t", durationSec,
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                output.toString()
        ), timeout);
    }

    static String run(List<String> command, Duration timeout) throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start();

        try (var out = process.getInputStream()) {
            // Читаем поток на виртуальном потоке, чтобы буфер ОС не заблокировал процесс
            var reader = Thread.ofVirtual().start(() -> {
                try {
                    return;
                } catch (Exception ignored) {
                }
            });
            byte[] bytes = readWithTimeout(process, out, timeout, reader);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static byte[] readWithTimeout(
            Process process,
            java.io.InputStream out,
            Duration timeout,
            Thread dummy
    ) throws IOException, InterruptedException {
        var buffer = new java.io.ByteArrayOutputStream();
        Thread pump = Thread.ofVirtual().start(() -> {
            try {
                out.transferTo(buffer);
            } catch (IOException ignored) {
            }
        });

        boolean finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        if (!finished) {
            process.destroyForcibly();
            pump.join(1000);
            throw new IllegalStateException("Таймаут процесса: " + process.info().command().orElse(""));
        }

        pump.join();
        int exitCode = process.exitValue();
        if (exitCode != 0) {
            throw new IllegalStateException("Код выхода " + exitCode + ":\n" + buffer.toString(StandardCharsets.UTF_8));
        }
        return buffer.toByteArray();
    }
}
