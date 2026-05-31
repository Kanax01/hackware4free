package me.hackware.api.util;

import java.io.DataOutput;

import org.jetbrains.annotations.NotNull;

/**
 * A {@link DataOutput} implementation that counts bytes written without
 * actually storing any data.  Used to measure the serialised size of NBT
 * or other encoded structures.
 */
public class ByteCountDataOutput implements DataOutput {
    public static final ByteCountDataOutput INSTANCE = new ByteCountDataOutput();

    private int count;

    public int getCount() { return count; }
    public void reset()   { count = 0; }

    @Override public void write(int b)                                        { count++; }
    @Override public void write(byte[] b)                                     { count += b.length; }
    @Override public void write(byte @NotNull [] b, int off, int len)         { count += len; }
    @Override public void writeBoolean(boolean v)                             { count++; }
    @Override public void writeByte(int v)                                    { count++; }
    @Override public void writeShort(int v)                                   { count += 2; }
    @Override public void writeChar(int v)                                    { count += 2; }
    @Override public void writeInt(int v)                                     { count += 4; }
    @Override public void writeLong(long v)                                   { count += 8; }
    @Override public void writeFloat(float v)                                 { count += 4; }
    @Override public void writeDouble(double v)                               { count += 8; }
    @Override public void writeBytes(String s)                                { count += s.length(); }
    @Override public void writeChars(String s)                                { count += s.length() * 2; }

    @Override
    public void writeUTF(@NotNull String s) {
        count += 2 + utfLength(s);
    }

    private static long utfLength(String s) {
        long len = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x0001 && c <= 0x007F) len++;
            else if (c > 0x07FF)            len += 3;
            else                            len += 2;
        }
        return len;
    }
}
