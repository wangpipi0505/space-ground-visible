package com.runisys.orbit.spacevisibility.infrastructure.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/**
 * 运行根下只使用UUID目录和固定source.bin。复制流时计算SHA并限制20MiB；原名称永不参与路径。
 * 每次访问检查全部祖先及最终文件的NOFOLLOW属性，拒绝预置符号链接。运行根应由进程独占， 不声称能防止拥有同一目录写权限的恶意本机进程在检查后替换祖先（文件系统TOCTOU边界）。
 */
public class CatalogFileStorage {
    private final Path root;

    public CatalogFileStorage(Path root) {
        this.root = Objects.requireNonNull(root).toAbsolutePath().normalize();
    }
    /** 复制成功才返回摘要和大小；任何异常删除本次半文件和UUID目录。 */
    public StoredFile save(String batchId, InputStream input) {
        Path dir = directory(batchId),
                temporary = dir.resolve("source.part"),
                target = dir.resolve("source.bin");
        boolean created = false;
        try {
            safe(root);
            Files.createDirectories(root);
            safe(root);
            Files.createDirectory(dir);
            created = true;
            safe(dir);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            try (FileChannel channel =
                    FileChannel.open(
                            temporary,
                            StandardOpenOption.CREATE_NEW,
                            StandardOpenOption.WRITE,
                            LinkOption.NOFOLLOW_LINKS)) {
                OutputStream out = Channels.newOutputStream(channel);
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (n == 0) continue;
                    size += n;
                    if (size > CatalogFileParser.MAX_BYTES)
                        throw new CatalogException("FILE_LIMIT", "文件超过20MiB", 413);
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                channel.force(true);
            }
            if (size == 0) throw new CatalogException("EMPTY_FILE", "文件不能为空");
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            return new StoredFile(hex(digest.digest()), size);
        } catch (Exception e) {
            if (created) delete(batchId);
            if (e instanceof CatalogException) throw (CatalogException) e;
            throw new CatalogException("UPLOAD_IO_FAILED", "原文件保存失败", 500);
        }
    }
    /** 只读取受控批次固定原文件；流由调用者关闭。 */
    public InputStream open(String batchId) {
        Path file = directory(batchId).resolve("source.bin");
        try {
            safe(file);
            return Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException e) {
            throw new CatalogException("SOURCE_UNAVAILABLE", "批次原文件不可读取", 500);
        }
    }
    /** 上传数据库失败或幂等重用时补偿删除；不递归删除，不跟随链接。失败以异常报告，避免谎报已清理。 */
    public void delete(String batchId) {
        Path dir = directory(batchId);
        try {
            safe(dir);
            Files.deleteIfExists(dir.resolve("source.part"));
            Files.deleteIfExists(dir.resolve("source.bin"));
            Files.deleteIfExists(dir);
        } catch (IOException e) {
            throw new CatalogException("SOURCE_CLEANUP_FAILED", "上传临时文件清理失败", 500);
        }
    }

    private Path directory(String id) {
        if (id == null
                || !id.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
            throw new CatalogException("INVALID_BATCH_ID", "批次ID无效");
        Path path = root.resolve(id).normalize();
        if (!path.startsWith(root)) throw new CatalogException("INVALID_BATCH_ID", "批次路径无效");
        return path;
    }

    private void safe(Path path) throws IOException {
        Path current = path.getRoot();
        for (Path piece : path) {
            current = current.resolve(piece);
            if (Files.isSymbolicLink(current))
                throw new CatalogException("UNSAFE_STORAGE_PATH", "存储路径含符号链接");
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)
                    && !current.toRealPath(LinkOption.NOFOLLOW_LINKS).equals(current.toRealPath()))
                throw new CatalogException("UNSAFE_STORAGE_PATH", "存储路径含重定向链接");
        }
        if (path.startsWith(root)
                && Files.exists(path, LinkOption.NOFOLLOW_LINKS)
                && Files.exists(root, LinkOption.NOFOLLOW_LINKS)
                && !path.toRealPath().startsWith(root.toRealPath()))
            throw new CatalogException("UNSAFE_STORAGE_PATH", "存储路径越界");
    }

    public static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte b : bytes) result.append(String.format(Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }
    /** 保存结果不含绝对路径；摘要针对实际复制的原始字节。 */
    public static final class StoredFile {
        public final String sha256;
        public final long size;

        StoredFile(String sha256, long size) {
            this.sha256 = sha256;
            this.size = size;
        }
    }
}
