package mapk.apk;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

final class StringPool {
    private final String[] strings;

    private StringPool(String[] strings) {
        this.strings = strings;
    }

    static StringPool parse(ByteBuffer buf, int chunkStart) {
        int headerSize = buf.getShort(chunkStart + 2) & 0xFFFF;
        int stringCount = buf.getInt(chunkStart + 8);
        int flags = buf.getInt(chunkStart + 16);
        int stringsStart = buf.getInt(chunkStart + 20);
        boolean utf8 = (flags & 0x100) != 0;

        int offsetsBase = chunkStart + headerSize;
        int stringsBase = chunkStart + stringsStart;
        String[] result = new String[Math.max(0, stringCount)];

        for(int i = 0; i < stringCount; i++) {
            int offset = buf.getInt(offsetsBase + i * 4);
            int pos = stringsBase + offset;
            if(pos < 0 || pos >= buf.limit()) {
                result[i] = "";
                continue;
            }
            if(utf8) {
                result[i] = readUtf8String(buf, pos);
            } else {
                result[i] = readUtf16String(buf, pos);
            }
        }
        return new StringPool(result);
    }

    private static String readUtf8String(ByteBuffer buf, int pos) {
        //skip char count varint (1 or 2 bytes)
        int first = buf.get(pos) & 0xFF;
        pos += ((first & 0x80) != 0) ? 2 : 1;

        int b0 = buf.get(pos) & 0xFF;
        pos++;
        int byteLen = b0;
        if((b0 & 0x80) != 0) {
            int b1 = buf.get(pos) & 0xFF;
            pos++;
            byteLen = ((b0 & 0x7F) << 8) | b1;
        }
        if(byteLen < 1) {
            return "";
        }
        int safeLen = Math.min(byteLen, buf.limit() - pos);
        byte[] bytes = new byte[safeLen];
        for(int i = 0; i < safeLen; i++) {
            bytes[i] = buf.get(pos + i);
        }
        return decodeModifiedUtf8(bytes);
    }

    private static String decodeModifiedUtf8(byte[] bytes) {
        boolean ascii = true;
        for(int i = 0; i < bytes.length; i++) {
            if(bytes[i] < 0) {
                ascii = false;
                break;
            }
        }
        if(ascii) {
            return new String(bytes, StandardCharsets.US_ASCII);
        }

        //aapt2 encodes supplementary codepoints as cesu-8 surrogate pairs
        char[] out = new char[bytes.length];
        int outLen = 0;
        int len = bytes.length;
        int i = 0;
        while(i < len) {
            int b0 = bytes[i] & 0xFF;
            if(b0 < 0x80) {
                out[outLen++] = (char) b0;
                i++;
            } else if((b0 & 0xE0) == 0xC0 && i + 1 < len) {
                int b1 = bytes[i + 1] & 0xFF;
                if((b1 & 0xC0) == 0x80) {
                    out[outLen++] = (char) (((b0 & 0x1F) << 6) | (b1 & 0x3F));
                    i += 2;
                } else {
                    out[outLen++] = '\uFFFD';
                    i++;
                }
            } else if((b0 & 0xF0) == 0xE0 && i + 2 < len) {
                int b1 = bytes[i + 1] & 0xFF;
                int b2 = bytes[i + 2] & 0xFF;
                if((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                    out[outLen++] = (char) (((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F));
                    i += 3;
                } else {
                    out[outLen++] = '\uFFFD';
                    i++;
                }
            } else if((b0 & 0xF8) == 0xF0 && i + 3 < len) {
                int b1 = bytes[i + 1] & 0xFF;
                int b2 = bytes[i + 2] & 0xFF;
                int b3 = bytes[i + 3] & 0xFF;
                if((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                    int cp = ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                    if(cp >= 0x10000 && cp <= 0x10FFFF) {
                        out[outLen++] = Character.highSurrogate(cp);
                        out[outLen++] = Character.lowSurrogate(cp);
                    } else {
                        out[outLen++] = '\uFFFD';
                    }
                    i += 4;
                } else {
                    out[outLen++] = '\uFFFD';
                    i++;
                }
            } else {
                out[outLen++] = '\uFFFD';
                i++;
            }
        }
        return new String(out, 0, outLen);
    }

    private static String readUtf16String(ByteBuffer buf, int pos) {
        int u0 = buf.getShort(pos) & 0xFFFF;
        pos += 2;
        int charLen = u0;
        if((u0 & 0x8000) != 0) {
            int u1 = buf.getShort(pos) & 0xFFFF;
            pos += 2;
            charLen = ((u0 & 0x7FFF) << 16) | u1;
        }
        if(charLen < 1) {
            return "";
        }
        int byteLen = Math.min(charLen * 2, buf.limit() - pos);
        byte[] bytes = new byte[byteLen];
        for(int i = 0; i < byteLen; i++) {
            bytes[i] = buf.get(pos + i);
        }
        return new String(bytes, StandardCharsets.UTF_16LE);
    }

    String get(int index) {
        if(index < 0 || index >= strings.length) {
            return null;
        }
        return strings[index];
    }

    int size() {
        return strings.length;
    }

    static ByteBuffer wrapLittleEndian(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        return buf;
    }
}
