package com.miaomiao.footprint;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.zip.InflaterInputStream;

/** 增量更新补丁（FPD1）应用：以已安装的旧 APK 为基底重建新 APK。
 *  格式与 tools/make_patch.py 对应。重建后校验长度+SHA256，
 *  不符抛异常，调用方回退全量下载。 */
public class PatchUtil {

    public static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        byte[] buf = new byte[65536];
        int len;
        while ((len = in.read(buf)) > 0) md.update(buf, 0, len);
        in.close();
        return toHex(md.digest());
    }

    static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte v : b) sb.append(String.format("%02x", v & 0xff));
        return sb.toString();
    }

    /** 用 patchFile 把 baseFile 重建成 outFile，返回新文件 SHA256。 */
    public static String applyPatch(File baseFile, File patchFile, File outFile) throws Exception {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(patchFile)));
        try {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (magic[0] != 'F' || magic[1] != 'P' || magic[2] != 'D' || magic[3] != '1')
                throw new Exception("bad patch magic");
            long newLen = in.readLong();
            byte[] expectSha = new byte[32];
            in.readFully(expectSha);
            int ops = in.readInt();
            RandomAccessFile base = new RandomAccessFile(baseFile, "r");
            OutputStream out = new FileOutputStream(outFile);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long written = 0;
            byte[] buf = new byte[65536];
            try {
                for (int i = 0; i < ops; i++) {
                    int type = in.readByte();
                    if (type == 0) { // COPY from base
                        long off = in.readLong();
                        long len = in.readLong();
                        base.seek(off);
                        long remain = len;
                        while (remain > 0) {
                            int take = (int) Math.min(buf.length, remain);
                            int r = base.read(buf, 0, take);
                            if (r <= 0) throw new Exception("base truncated");
                            out.write(buf, 0, r);
                            md.update(buf, 0, r);
                            written += r;
                            remain -= r;
                        }
                    } else if (type == 1) { // LITERAL zlib
                        int compLen = in.readInt();
                        int rawLen = in.readInt();
                        byte[] comp = new byte[compLen];
                        in.readFully(comp);
                        InflaterInputStream zin = new InflaterInputStream(
                                new java.io.ByteArrayInputStream(comp));
                        long remain = rawLen;
                        while (remain > 0) {
                            int take = (int) Math.min(buf.length, remain);
                            int r = zin.read(buf, 0, take);
                            if (r <= 0) throw new Exception("literal truncated");
                            out.write(buf, 0, r);
                            md.update(buf, 0, r);
                            written += r;
                            remain -= r;
                        }
                        zin.close();
                    } else {
                        throw new Exception("bad patch op " + type);
                    }
                }
            } finally {
                out.close();
                base.close();
            }
            if (written != newLen) throw new Exception("patch size mismatch");
            String sha = toHex(md.digest());
            if (!sha.equals(toHex(expectSha))) throw new Exception("patch sha mismatch");
            return sha;
        } finally {
            in.close();
        }
    }
}
