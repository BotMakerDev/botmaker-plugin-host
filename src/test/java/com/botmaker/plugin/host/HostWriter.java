// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.plugin.host;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * The host as {@code RunHostFoldersTest} needs it: another process, which writes a class under the folder's lock, says
 * so, and puts the old text back when told, as after a write that does not compile. A file lock is the process's, so
 * the test's own could not stand for it. Given the lock's file alone, it says whether the lock is held.
 */
final class HostWriter {

    private HostWriter() {}

    /** Arguments: the lock's file, the class's file, the text to write for a while. */
    public static void main(String[] args) throws IOException {
        if (args.length == 1) {
            try (FileChannel channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE);
                 FileLock lock = channel.tryLock()) {
                System.out.println(lock == null ? "held" : "free");
            }
            return;
        }
        Path file = Path.of(args[1]);
        try (FileChannel channel = FileChannel.open(Path.of(args[0]), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE);
             FileLock ignored = channel.lock()) {
            String before = Files.readString(file);
            Files.writeString(file, args[2]);
            System.out.println("written");
            if (System.in.read() < 0) return;
            Files.writeString(file, before);
        }
    }
}
