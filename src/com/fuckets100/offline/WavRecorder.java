package com.fuckets100.offline;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

/** 16kHz / 单声道 / 16bit 的 WAV 录音机（讯飞评测最兼容的格式）。 */
public final class WavRecorder {

    private static final int RATE = 16000;

    private AudioRecord record;
    private Thread thread;
    private volatile boolean running;
    private long pcmBytes;
    private File out;

    public boolean isRecording() {
        return running;
    }

    public void start(File file) throws IOException {
        if (running) return;
        out = file;
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) min = 4096;
        record = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, 8192));
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            record = null;
            throw new IOException("麦克风初始化失败（可能被占用或没有权限）");
        }
        if (file.exists()) file.delete();
        final FileOutputStream fos = new FileOutputStream(file);
        try {
            fos.write(new byte[44]);
        } catch (IOException ignored) {
        }

        running = true;
        pcmBytes = 0;
        record.startRecording();
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buf = new byte[4096];
                while (running) {
                    int n;
                    try {
                        n = record.read(buf, 0, buf.length);
                    } catch (Exception e) {
                        break;
                    }
                    if (n > 0) {
                        try {
                            fos.write(buf, 0, n);
                        } catch (IOException e) {
                            break;
                        }
                        pcmBytes += n;
                    }
                }
                try {
                    fos.close();
                } catch (IOException ignored) {
                }
                writeHeader(file, pcmBytes);
            }
        }, "wav-record");
        thread.start();
    }

    public int stop() {
        if (!running) return 0;
        running = false;
        try {
            if (record != null) record.stop();
        } catch (Exception ignored) {
        }
        try {
            if (thread != null) thread.join(2000);
        } catch (InterruptedException ignored) {
        }
        try {
            if (record != null) record.release();
        } catch (Exception ignored) {
        }
        record = null;
        int seconds = (int) (pcmBytes / (RATE * 2));
        return seconds;
    }

    private static void writeHeader(File file, long dataBytes) {
        try {
            RandomAccessFile raf = new RandomAccessFile(file, "rw");
            try {
                raf.seek(0);
                byte[] header = new byte[44];
                int dataLen = (int) Math.min(dataBytes, Integer.MAX_VALUE - 64);
                header[0] = 'R';
                header[1] = 'I';
                header[2] = 'F';
                header[3] = 'F';
                putInt(header, 4, 36 + dataLen);
                header[8] = 'W';
                header[9] = 'A';
                header[10] = 'V';
                header[11] = 'E';
                header[12] = 'f';
                header[13] = 'm';
                header[14] = 't';
                header[15] = ' ';
                putInt(header, 16, 16);
                putShort(header, 20, (short) 1);
                putShort(header, 22, (short) 1);
                putInt(header, 24, RATE);
                putInt(header, 28, RATE * 2);
                putShort(header, 32, (short) 2);
                putShort(header, 34, (short) 16);
                header[36] = 'd';
                header[37] = 'a';
                header[38] = 't';
                header[39] = 'a';
                putInt(header, 40, dataLen);
                raf.write(header);
            } finally {
                raf.close();
            }
        } catch (IOException ignored) {
        }
    }

    private static void putInt(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
        b[off + 2] = (byte) ((v >> 16) & 0xff);
        b[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static void putShort(byte[] b, int off, short v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
    }
}
