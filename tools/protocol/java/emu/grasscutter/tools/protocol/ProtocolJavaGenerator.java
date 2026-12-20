package emu.grasscutter.tools.protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Regenerates the checked-in protocol Java from the split sources.
 *
 * <p>Usage: {@code ProtocolJavaGenerator <protoc> <proto-dir> <java-out>}. Every {@code .proto} in
 * the proto directory is compiled with protoc, in batches so the command line stays short on
 * Windows, replacing only the generated protocol package while preserving support sources.
 */
public final class ProtocolJavaGenerator {
    private static final int FILES_PER_PROTOC_INVOCATION = 256;
    private static final String FALLTHROUGH_COMMENT =
            "(?:[ \\t]*// fall ?through|\\R[ \\t]*// fall through)";
    private static final Pattern ONEOF_FALLTHROUGH_SWITCH =
            Pattern.compile(
                    "(?m)^([ \\t]*)switch \\(([A-Za-z_$][A-Za-z0-9_$]*)\\) \\{\\R"
                            + "[ \\t]*default:\\R"
                            + "[ \\t]*([A-Za-z_$][A-Za-z0-9_$]*\\(\\);)"
                            + FALLTHROUGH_COMMENT
                            + "\\R"
                            + "[ \\t]*case 0:\\R"
                            + "[ \\t]*\\2 = (\\d+);\\R"
                            + "[ \\t]*(bitField\\d+_ \\|= [^;]+;)"
                            + FALLTHROUGH_COMMENT
                            + "\\R"
                            + "[ \\t]*case \\4:\\R"
                            + "[ \\t]*break;\\R"
                            + "[ \\t]*\\}");

    private ProtocolJavaGenerator() {}

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "usage: ProtocolJavaGenerator <protoc> <proto-dir> <java-out>");
        }
        var protoc = Path.of(args[0]).toAbsolutePath().normalize();
        var protoDir = Path.of(args[1]).toAbsolutePath().normalize();
        var javaOut = Path.of(args[2]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(protoc)) {
            throw new IllegalStateException("protoc executable was not found: " + protoc);
        }
        if (!Files.isDirectory(protoDir)) {
            throw new IllegalStateException("proto directory was not found: " + protoDir);
        }

        List<String> protoFiles;
        try (Stream<Path> files = Files.list(protoDir)) {
            protoFiles =
                    files.map(path -> path.getFileName().toString())
                            .filter(name -> name.endsWith(".proto"))
                            .sorted()
                            .toList();
        }
        if (protoFiles.isEmpty()) {
            throw new IllegalStateException("no .proto files in " + protoDir);
        }

        var protoJavaOut = javaOut.resolve("emu/grasscutter/net/proto");
        deleteDirectory(protoJavaOut);
        Files.createDirectories(javaOut);
        Files.createDirectories(protoJavaOut);
        for (int offset = 0; offset < protoFiles.size(); offset += FILES_PER_PROTOC_INVOCATION) {
            var command = new ArrayList<String>();
            command.add(protoc.toString());
            command.add("--proto_path=" + protoDir);
            command.add("--java_out=" + javaOut);
            command.addAll(
                    protoFiles.subList(
                            offset,
                            Math.min(offset + FILES_PER_PROTOC_INVOCATION, protoFiles.size())));
            var process = new ProcessBuilder(command).redirectErrorStream(true).start();
            var output =
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() != 0) {
                throw new IllegalStateException("protoc failed:\n" + output);
            }
        }

        prepareSerializableGeneratedFields(protoJavaOut);

        long javaFiles;
        try (Stream<Path> files = Files.walk(protoJavaOut)) {
            javaFiles = files.filter(path -> path.toString().endsWith(".java")).count();
        }
        if (javaFiles != protoFiles.size()) {
            throw new IllegalStateException(
                    "protoc generated "
                            + javaFiles
                            + " Java files from "
                            + protoFiles.size()
                            + " .proto files");
        }
        System.out.println("Generated " + javaFiles + " protocol Java files into " + javaOut);
    }

    private static void deleteDirectory(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        try (Stream<Path> paths = Files.walk(directory)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }

    private static void prepareSerializableGeneratedFields(Path javaOut) throws IOException {
        try (Stream<Path> files = Files.walk(javaOut)) {
            for (var javaFile : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var original = Files.readString(javaFile, StandardCharsets.UTF_8);
                var source = rewriteOneofFallthroughSwitches(original);
                var updated =
                        source.replaceAll(
                                        "(?m)^([ \\t]*)@SuppressWarnings\\(\"serial\"\\)\\R(?=[ \\t]*private com\\.google\\.protobuf\\.Internal\\.(?:ProtobufList|IntList|LongList|FloatList|DoubleList|BooleanList|StringList)\\b)",
                                        "")
                                .replace(
                                        "com.google.protobuf.Internal.ProtobufList<",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList<")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.IntList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableIntList")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.LongList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableLongList")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.FloatList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableFloatList")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.DoubleList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableDoubleList")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.BooleanList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableBooleanList")
                                .replaceAll(
                                        Pattern.quote("com.google.protobuf.Internal.StringList")
                                                + "(?![A-Za-z0-9_$])",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList<java.lang.String>")
                                .replace(
                                        "com.google.protobuf.Internal.ProtobufList.concatenate(",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.concatenate(")
                                .replace(
                                        "emptyIntList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyIntList()")
                                .replace(
                                        "emptyLongList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyLongList()")
                                .replace(
                                        "emptyFloatList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyFloatList()")
                                .replace(
                                        "emptyDoubleList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyDoubleList()")
                                .replace(
                                        "emptyBooleanList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyBooleanList()")
                                .replace(
                                        "emptyStringList()",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyStringList()")
                                .replaceAll(
                                        "(?<![A-Za-z0-9_$.])emptyList\\(",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.emptyList(")
                                .replaceAll(
                                        "(?<![A-Za-z0-9_$.])makeMutableCopy\\(",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.makeMutableCopy(")
                                .replaceAll(
                                        "(?<![A-Za-z0-9_$])([A-Za-z_$][A-Za-z0-9_$]*)\\.buildProtobufList\\(\\)",
                                        "emu.grasscutter.tools.protocol.SerializableProtobufList.makeImmutableCopy($1.buildProtobufList())");
                if (!updated.equals(original)) {
                    Files.writeString(javaFile, updated, StandardCharsets.UTF_8);
                }
            }
        }
    }

    private static String rewriteOneofFallthroughSwitches(String source) {
        return ONEOF_FALLTHROUGH_SWITCH
                .matcher(source)
                .replaceAll(
                        "$1if ($2 != $4) {\n"
                                + "$1  if ($2 != 0) {\n"
                                + "$1    $3\n"
                                + "$1  }\n"
                                + "$1  $2 = $4;\n"
                                + "$1  $5\n"
                                + "$1}");
    }
}
