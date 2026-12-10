package fr.seal1s.offline;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Protocole officiel Xiaomi Walkie-Talkie 1S (Seal, service AEE7, deviceType=5).
 * Framing 0xFE 0x01 + totalLen(BE16) + cmd(BE16) + serial(BE16) + protobuf + CRC16(BE16).
 */
public final class SealProtocol {

    public static final int CMD_DOLPHIN_NORMAL    = 0x2719;
    public static final int CMD_DOLPHIN_UPDATE    = 0x2718;
    public static final int CMD_CONNECT           = 0x4E21;
    public static final int CMD_CONNECT_RESP      = 0x4E22;
    public static final int CMD_PARAM_GET         = 0x4E23;
    public static final int CMD_PARAM_SET         = 0x4E24;
    public static final int CMD_PARAM_RESP        = 0x4E25;
    public static final int CMD_STATE_GET         = 0x4E26;
    public static final int CMD_STATE_SET         = 0x4E27;
    public static final int CMD_STATE_RESP        = 0x4E28;
    public static final int CMD_CHANNEL_QUERY     = 0x4E29;
    public static final int CMD_CHANNEL_MODIFY    = 0x4E2A;
    public static final int CMD_CHANNEL_RESP      = 0x4E2B;

    private static final int[] CRC_TABLE = {
        0x0000, 0x1189, 0x2312, 0x329b, 0x4624, 0x57ad, 0x6536, 0x74bf,
        0x8c48, 0x9dc1, 0xaf5a, 0xbed3, 0xca6c, 0xdbe5, 0xe97e, 0xf8f7,
        0x1081, 0x0108, 0x3393, 0x221a, 0x56a5, 0x472c, 0x75b7, 0x643e,
        0x9cc9, 0x8d40, 0xbfdb, 0xae52, 0xdaed, 0xcb64, 0xf9ff, 0xe876,
        0x2102, 0x308b, 0x0210, 0x1399, 0x6726, 0x76af, 0x4434, 0x55bd,
        0xad4a, 0xbcc3, 0x8e58, 0x9fd1, 0xeb6e, 0xfae7, 0xc87c, 0xd9f5,
        0x3183, 0x200a, 0x1291, 0x0318, 0x77a7, 0x662e, 0x54b5, 0x453c,
        0xbdcb, 0xac42, 0x9ed9, 0x8f50, 0xfbef, 0xea66, 0xd8fd, 0xc974,
        0x4204, 0x538d, 0x6116, 0x709f, 0x0420, 0x15a9, 0x2732, 0x36bb,
        0xce4c, 0xdfc5, 0xed5e, 0xfcd7, 0x8868, 0x99e1, 0xab7a, 0xbaf3,
        0x5285, 0x430c, 0x7197, 0x601e, 0x14a1, 0x0528, 0x37b3, 0x263a,
        0xdecd, 0xcf44, 0xfddf, 0xec56, 0x98e9, 0x8960, 0xbbfb, 0xaa72,
        0x6306, 0x728f, 0x4014, 0x519d, 0x2522, 0x34ab, 0x0630, 0x17b9,
        0xef4e, 0xfec7, 0xcc5c, 0xddd5, 0xa96a, 0xb8e3, 0x8a78, 0x9bf1,
        0x7387, 0x620e, 0x5095, 0x411c, 0x35a3, 0x242a, 0x16b1, 0x0738,
        0xffcf, 0xee46, 0xdcdd, 0xcd54, 0xb9eb, 0xa862, 0x9af9, 0x8b70,
        0x8408, 0x9581, 0xa71a, 0xb693, 0xc22c, 0xd3a5, 0xe13e, 0xf0b7,
        0x0840, 0x19c9, 0x2b52, 0x3adb, 0x4e64, 0x5fed, 0x6d76, 0x7cff,
        0x9489, 0x8500, 0xb79b, 0xa612, 0xd2ad, 0xc324, 0xf1bf, 0xe036,
        0x18c1, 0x0948, 0x3bd3, 0x2a5a, 0x5ee5, 0x4f6c, 0x7df7, 0x6c7e,
        0xa50a, 0xb483, 0x8618, 0x9791, 0xe32e, 0xf2a7, 0xc03c, 0xd1b5,
        0x2942, 0x38cb, 0x0a50, 0x1bd9, 0x6f66, 0x7eef, 0x4c74, 0x5dfd,
        0xb58b, 0xa402, 0x9699, 0x8710, 0xf3af, 0xe226, 0xd0bd, 0xc134,
        0x39c3, 0x284a, 0x1ad1, 0x0b58, 0x7fe7, 0x6e6e, 0x5cf5, 0x4d7c,
        0xc60c, 0xd785, 0xe51e, 0xf497, 0x8028, 0x91a1, 0xa33a, 0xb2b3,
        0x4a44, 0x5bcd, 0x6956, 0x78df, 0x0c60, 0x1de9, 0x2f72, 0x3efb,
        0xd68d, 0xc704, 0xf59f, 0xe416, 0x90a9, 0x8120, 0xb3bb, 0xa232,
        0x5ac5, 0x4b4c, 0x79d7, 0x685e, 0x1ce1, 0x0d68, 0x3ff3, 0x2e7a,
        0xe70e, 0xf687, 0xc41c, 0xd595, 0xa12a, 0xb0a3, 0x8238, 0x93b1,
        0x6b46, 0x7acf, 0x4854, 0x59dd, 0x2d62, 0x3ceb, 0x0e70, 0x1ff9,
        0xf78f, 0xe606, 0xd49d, 0xc514, 0xb1ab, 0xa022, 0x92b9, 0x8330,
        0x7bc7, 0x6a4e, 0x58d5, 0x495c, 0x3de3, 0x2c6a, 0x1ef1, 0x0f78
    };

    public static int crc16(byte[] data, int len) {
        int crc = 0xFFFF;
        for (int i = 0; i < len; i++) {
            int idx = (crc ^ (data[i] & 0xFF)) & 0xFF;
            crc = ((crc >>> 8) & 0xFFFF) ^ CRC_TABLE[idx];
        }
        return crc & 0xFFFF;
    }

    public static byte[] wrapDolphinFrame(int serial, byte[] payload) {
        int totalLen = 8 + payload.length;
        byte[] frame = new byte[totalLen];
        frame[0] = (byte) 0xFE;
        frame[1] = 0x01;
        frame[2] = (byte) ((totalLen >>> 8) & 0xFF);
        frame[3] = (byte) (totalLen & 0xFF);
        frame[4] = (byte) ((CMD_DOLPHIN_NORMAL >>> 8) & 0xFF);
        frame[5] = (byte) (CMD_DOLPHIN_NORMAL & 0xFF);
        frame[6] = (byte) ((serial >>> 8) & 0xFF);
        frame[7] = (byte) (serial & 0xFF);
        System.arraycopy(payload, 0, frame, 8, payload.length);
        return frame;
    }

    public static byte[] wrapFrame(int cmd, int serial, byte[] payload) {
        int totalLen = 8 + payload.length + 2;
        byte[] frame = new byte[totalLen];
        frame[0] = (byte) 0xFE;
        frame[1] = 0x01;
        frame[2] = (byte) ((totalLen >>> 8) & 0xFF);
        frame[3] = (byte) (totalLen & 0xFF);
        frame[4] = (byte) ((cmd >>> 8) & 0xFF);
        frame[5] = (byte) (cmd & 0xFF);
        frame[6] = (byte) ((serial >>> 8) & 0xFF);
        frame[7] = (byte) (serial & 0xFF);
        System.arraycopy(payload, 0, frame, 8, payload.length);
        int crc = crc16(frame, 8 + payload.length);
        frame[8 + payload.length] = (byte) ((crc >>> 8) & 0xFF);
        frame[9 + payload.length] = (byte) (crc & 0xFF);
        return frame;
    }

    // --- Minimal Protobuf encoder/decoder ---
    public static void writeVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while ((v & ~0x7FL) != 0) {
            out.write((int) ((v & 0x7FL) | 0x80L));
            v >>>= 7;
        }
        out.write((int) v);
    }

    public static void writeIntField(ByteArrayOutputStream out, int field, long value) {
        writeVarint(out, ((long) field << 3));
        writeVarint(out, value);
    }

    public static void writeBytesField(ByteArrayOutputStream out, int field, byte[] bytes) {
        writeVarint(out, ((long) field << 3) | 2L);
        writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    public static byte[] encodeDolphinConnect(int version, Integer deviceId) {
        ByteArrayOutputStream conn = new ByteArrayOutputStream();
        writeIntField(conn, 1, version); // version
        writeIntField(conn, 2, 1);       // CONNCODE.CONNECT (1)
        if (deviceId != null) {
            writeIntField(conn, 3, deviceId);
        }
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 1, conn.toByteArray()); // Command.connectQuery = field 1
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinParamQuery(int version) {
        ByteArrayOutputStream pq = new ByteArrayOutputStream();
        writeIntField(pq, 1, version);
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 5, pq.toByteArray()); // Command.paramQuery = field 5
        return cmd.toByteArray();
    }

    /**
     * Commande officielle Dolphin ParamUpdate.stateMode (transport/d.smali):
     * 0 = SINGLE, 1 = DOUBLE, 5 = SCAN_CH, 6 = SCAN_FREQ.
     */
    public static byte[] encodeDolphinStateMode(int version, int stateMode) {
        ByteArrayOutputStream pu = new ByteArrayOutputStream();
        writeIntField(pu, 1, version);
        writeIntField(pu, 10, stateMode); // ParamUpdate.stateMode = field 10
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 6, pu.toByteArray()); // Command.paramUpdate = field 6
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinStateQuery(int version) {
        ByteArrayOutputStream su = new ByteArrayOutputStream();
        writeIntField(su, 1, version); // version
        writeIntField(su, 3, 5);       // CHOPTION.ST_QUERY = 5
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 8, su.toByteArray()); // Command.stateQuery = field 8
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinChannelQueryPair(int version, int chType, int no1, int no2) {
        ByteArrayOutputStream su = new ByteArrayOutputStream();
        writeIntField(su, 1, version); // version
        writeIntField(su, 3, 3);       // CHOPTION.CH_QUERY = 3
        if (no1 >= 0) {
            ByteArrayOutputStream c1 = new ByteArrayOutputStream();
            writeIntField(c1, 2, chType); // type
            writeIntField(c1, 3, no1);    // no
            writeBytesField(su, 4, c1.toByteArray()); // ch1
        }
        if (no2 >= 0) {
            ByteArrayOutputStream c2 = new ByteArrayOutputStream();
            writeIntField(c2, 2, chType); // type
            writeIntField(c2, 3, no2);    // no
            writeBytesField(su, 5, c2.toByteArray()); // ch2
        }
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 8, su.toByteArray()); // Command.stateQuery = field 8
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinChannelWrite(int version, int option, int no, int chType, int freqHz, String name, int freq2Hz,
                                                   int cssType, int cssCode, int cssInvert,
                                                   int cssType2, int cssCode2, int cssInvert2) {
        ByteArrayOutputStream ch = new ByteArrayOutputStream();
        writeIntField(ch, 1, freqHz);
        writeIntField(ch, 2, chType);
        writeIntField(ch, 3, no);
        byte[] nameBytes;
        try {
            nameBytes = name.getBytes(Charset.forName("GB2312"));
        } catch (Exception e) {
            nameBytes = name.getBytes();
        }
        writeBytesField(ch, 4, nameBytes);
        if (chType == 8) {
            writeIntField(ch, 7, cssType);
            writeIntField(ch, 8, cssCode);
            writeIntField(ch, 9, cssInvert);
            writeIntField(ch, 10, freq2Hz);
            writeIntField(ch, 11, cssType2);
            writeIntField(ch, 12, cssCode2);
            writeIntField(ch, 13, cssInvert2);
        }
        ByteArrayOutputStream su = new ByteArrayOutputStream();
        writeIntField(su, 1, version);
        writeIntField(su, 3, option); // CH_INSERT=0, CH_DELETE=1, CH_MODIFY=2
        writeBytesField(su, 4, ch.toByteArray());
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 8, su.toByteArray());
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinChannelDelete(int version, int chType, int no) {
        ByteArrayOutputStream ch = new ByteArrayOutputStream();
        writeIntField(ch, 2, chType);
        writeIntField(ch, 3, no);
        ByteArrayOutputStream su = new ByteArrayOutputStream();
        writeIntField(su, 1, version);
        writeIntField(su, 3, 1); // CHOPTION.CH_DELETE = 1
        writeBytesField(su, 4, ch.toByteArray());
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 8, su.toByteArray());
        return cmd.toByteArray();
    }

    public static byte[] encodeDolphinSelectChannel(int version, int chType, int no) {
        ByteArrayOutputStream ch = new ByteArrayOutputStream();
        writeIntField(ch, 2, chType);
        writeIntField(ch, 3, no);
        ByteArrayOutputStream su = new ByteArrayOutputStream();
        writeIntField(su, 1, version);
        writeIntField(su, 3, 4); // CHOPTION.ST_UPDATE = 4
        writeBytesField(su, 4, ch.toByteArray()); // ch1
        ByteArrayOutputStream cmd = new ByteArrayOutputStream();
        writeBytesField(cmd, 8, su.toByteArray());
        return cmd.toByteArray();
    }

    public static byte[] encodeConnect(int deviceType, int appMode, Integer deviceId) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeIntField(out, 1, 1);          // version = 1
        writeIntField(out, 2, 1);          // connCode = SEAL_CONNECT (1)
        if (deviceId != null) {
            writeIntField(out, 3, deviceId);
        }
        writeIntField(out, 4, deviceType); // 5 = Seal
        writeIntField(out, 5, appMode);    // 0 = OWN_APP, 1 = MIJIA_APP
        return out.toByteArray();
    }

    public static byte[] encodeParamQuery() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeIntField(out, 1, 1); // version = 1
        writeIntField(out, 3, 2); // fullInquiry = 2
        return out.toByteArray();
    }

    public static byte[] encodeChannelStateQuery() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeIntField(out, 1, 1); // version = 1
        writeIntField(out, 3, 1); // ST_QUERY = 1
        return out.toByteArray();
    }

    public static byte[] encodeChannelQuery(int chType) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeIntField(out, 1, 1); // version = 1
        writeIntField(out, 2, 0); // result = CH_OK
        writeIntField(out, 3, 3); // option = QUERY (3)
        if (chType >= 0) {
            ByteArrayOutputStream ch = new ByteArrayOutputStream();
            writeIntField(ch, 2, chType);
            writeBytesField(out, 4, ch.toByteArray());
        }
        return out.toByteArray();
    }

    public static final class DecodedFrame {
        public final int cmd;
        public final int serial;
        public final byte[] payload;
        public final boolean crcOk;

        public DecodedFrame(int cmd, int serial, byte[] payload, boolean crcOk) {
            this.cmd = cmd;
            this.serial = serial;
            this.payload = payload;
            this.crcOk = crcOk;
        }
    }

    public static final class FrameParser {
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        public void reset() {
            buf.reset();
        }

        public List<DecodedFrame> feed(byte[] chunk) {
            buf.write(chunk, 0, chunk.length);
            List<DecodedFrame> out = new ArrayList<>();
            while (true) {
                byte[] b = buf.toByteArray();
                int head = -1;
                for (int i = 0; i < b.length - 1; i++) {
                    if ((b[i] & 0xFF) == 0xFE && (b[i + 1] & 0xFF) == 0x01) {
                        head = i;
                        break;
                    }
                }
                if (head < 0) {
                    buf.reset();
                    return out;
                }
                if (head > 0) {
                    buf.reset();
                    buf.write(b, head, b.length - head);
                    b = buf.toByteArray();
                }
                if (b.length < 8) return out;
                int totalLen = ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                int cmd = ((b[4] & 0xFF) << 8) | (b[5] & 0xFF);
                boolean isDolphin = (cmd == CMD_DOLPHIN_NORMAL || cmd == CMD_DOLPHIN_UPDATE);
                int minLen = isDolphin ? 8 : 10;
                if (totalLen < minLen || totalLen > 512) {
                    buf.reset();
                    if (b.length > 2) buf.write(b, 2, b.length - 2);
                    continue;
                }
                if (b.length < totalLen) return out;
                byte[] frame = new byte[totalLen];
                System.arraycopy(b, 0, frame, 0, totalLen);
                buf.reset();
                if (b.length > totalLen) {
                    buf.write(b, totalLen, b.length - totalLen);
                }
                int serial = ((frame[6] & 0xFF) << 8) | (frame[7] & 0xFF);
                if (isDolphin) {
                    byte[] payload = new byte[totalLen - 8];
                    System.arraycopy(frame, 8, payload, 0, payload.length);
                    out.add(new DecodedFrame(cmd, serial, payload, true));
                } else {
                    int crcExp = ((frame[totalLen - 2] & 0xFF) << 8) | (frame[totalLen - 1] & 0xFF);
                    int crcAct = crc16(frame, totalLen - 2);
                    byte[] payload = new byte[totalLen - 10];
                    System.arraycopy(frame, 8, payload, 0, payload.length);
                    out.add(new DecodedFrame(cmd, serial, payload, crcExp == crcAct));
                }
            }
        }
    }

    public static final class ProtoReader {
        private final byte[] data;
        private int pos = 0;

        public ProtoReader(byte[] data) {
            this.data = data;
        }

        public boolean hasMore() {
            return pos < data.length;
        }

        public long readVarint() {
            long result = 0;
            int shift = 0;
            while (pos < data.length && shift < 64) {
                int b = data[pos++] & 0xFF;
                result |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
            return result;
        }

        public byte[] readBytes() {
            int len = (int) readVarint();
            if (len < 0 || pos + len > data.length) {
                pos = data.length;
                return new byte[0];
            }
            byte[] out = new byte[len];
            System.arraycopy(data, pos, out, 0, len);
            pos += len;
            return out;
        }

        public void skip(int wire) {
            if (wire == 0) readVarint();
            else if (wire == 1) pos = Math.min(data.length, pos + 8);
            else if (wire == 2) readBytes();
            else if (wire == 5) pos = Math.min(data.length, pos + 4);
            else pos = data.length;
        }
    }

    public static String decodeGenericProto(byte[] data) {
        StringBuilder sb = new StringBuilder("{");
        ProtoReader r = new ProtoReader(data);
        boolean first = true;
        while (r.hasMore()) {
            long tag = r.readVarint();
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (!first) sb.append(", ");
            first = false;
            if (wire == 0) {
                sb.append("f").append(field).append("=").append(r.readVarint());
            } else if (wire == 2) {
                byte[] b = r.readBytes();
                sb.append("f").append(field).append("=bytes(").append(b.length).append(":").append(toHex(b)).append(")");
            } else {
                r.skip(wire);
                sb.append("f").append(field).append("(w").append(wire).append(")");
            }
        }
        sb.append("}");
        return sb.toString();
    }

    public static String decodeGb2312(byte[] b) {
        try {
            return new String(b, Charset.forName("GB2312")).trim();
        } catch (Exception e) {
            return new String(b).trim();
        }
    }

    public static String toHex(byte[] b) {
        if (b == null || b.length == 0) return "";
        StringBuilder sb = new StringBuilder(b.length * 3);
        for (int i = 0; i < b.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format("%02X", b[i] & 0xFF));
        }
        return sb.toString();
    }
}
