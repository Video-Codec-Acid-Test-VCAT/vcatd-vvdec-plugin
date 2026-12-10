/*
 * vcat-d (Video Codec Acid Test)
 *
 * SPDX-FileCopyrightText: Copyright (C) 2020-2026 vcat-d authors and RoncaTech
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * This file is part of vcat-d.
 *
 * vcat-d is free software: you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * vcat-d is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with vcat-d. If not, see <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * For proprietary/commercial use cases, a written GPL-3.0 waiver or
 * a separate commercial license is required from RoncaTech LLC.
 *
 * All vcat-d artwork is owned exclusively by RoncaTech LLC. Use of vcat-d logos
 * and artwork is permitted for the purpose of discussing, documenting,
 * or promoting vcat-d itself. Any other use requires prior written permission
 * from RoncaTech LLC.
 *
 * Contact: legal@roncatech.com
 */

package com.roncatech.libvcat.vvdec;

import android.util.Log;
import android.view.Surface;

import com.roncatech.vcat.decoder_plugin_api.MultiOutputDecoder;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.DecoderOutputBuffer;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import java.nio.ByteBuffer;

final class VvdecDecoder
        extends MultiOutputDecoder<DecoderInputBuffer, VvdecOutputBuffer, VvdecDecoderException> {

    // FLAG_DECODE_ONLY is no longer used. It marked empty outputs so SimpleDecoder would skip them;
    // the drain-all decoder never emits an empty output. Decode-only inputs (seeks) are left to
    // the renderer, which drops late pictures by timestamp, matching vcatd-dav2d-plugin.
    private static final int FLAG_END_OF_STREAM = C.BUFFER_FLAG_END_OF_STREAM;

    private static final int NUM_INPUT_BUFFERS  = 8;
    private static final int NUM_OUTPUT_BUFFERS = 8;

    private final int threads;

    private long nativeCtx; // 0 when released
    private Format inputFormat;
    private boolean eosSignaled = false;

    VvdecDecoder(int threads) throws VvdecDecoderException {
        super(
                new DecoderInputBuffer[NUM_INPUT_BUFFERS],
                new VvdecOutputBuffer[NUM_OUTPUT_BUFFERS],
                "vcat-vvdec-dec");

        this.threads = Math.max(0, threads); // 0=single, -1=auto (native clamps)

        nativeCtx = NativeVvdec.nativeCreate(this.threads);
        if (nativeCtx == 0) {
            throw new VvdecDecoderException("nativeCreate failed");
        }
    }

    void setOutputSurface(@androidx.annotation.Nullable Surface surface) {
        if (nativeCtx == 0) return;
        NativeVvdec.nativeSetSurface(nativeCtx, surface);
    }

    @Override
    public String getName() {
        return "vcat-vvdec-" + NativeVvdec.vvdecGetVersion();
    }

    /** Called by the renderer on input format changes. */
    void setInputFormat(Format format) {
        this.inputFormat = format;
        // A new format means new parameter sets; re-send them before the next sample.
        this.csdSent = false;
    }

    /**
     * Whether the codec-specific data from the container has been handed to vvdec yet.
     *
     * <p>For VVC in MP4 the VPS/SPS/PPS live in the {@code vvcC} box, not necessarily in the
     * samples. Media3's MP4 extractor ({@code VvcConfig}) extracts them into
     * {@code Format.initializationData} with Annex B start codes attached, but nothing used to
     * send them, so vvdec only ever worked on streams that happen to repeat their parameter sets
     * in-band. A stream that carries them solely in {@code vvcC} produced slices with no active
     * SPS: {@code vvdec_decode} returned {@code VVDEC_ERR_DEC_INPUT} (-4) for every access unit,
     * zero pictures came out, and the surface stayed black with no error dialog -- the decoder
     * was alive and rejecting everything.
     */
    private boolean csdSent = false;

    /**
     * Sends the container's parameter sets to vvdec, once per format.
     *
     * <p>Sent as their own access units ahead of the first sample rather than prepended to it,
     * which keeps the sample's own timestamp intact.
     */
    private VvdecDecoderException sendCsdIfNeeded() {
        if (csdSent || inputFormat == null || inputFormat.initializationData.isEmpty()) {
            csdSent = true;
            return null;
        }
        for (byte[] csd : inputFormat.initializationData) {
            if (csd == null || csd.length == 0) continue;
            ByteBuffer buf = ByteBuffer.allocateDirect(csd.length);
            buf.put(csd);
            buf.position(0);
            int rc = NativeVvdec.nativeQueueInput(nativeCtx, buf, 0, csd.length, 0L);
            if (rc != 0) {
                return new VvdecDecoderException("queueing parameter sets failed: " + rc);
            }
        }
        csdSent = true;
        return null;
    }

    @Override
    protected VvdecOutputBuffer createOutputBuffer() {
        return new VvdecOutputBuffer(
                new VideoDecoderOutputBuffer.Owner() {
                    @Override
                    public void releaseOutputBuffer(DecoderOutputBuffer buffer) {
                        VvdecDecoder.this.releaseOutputBuffer((VvdecOutputBuffer) buffer);
                    }
                });
    }

    @Override
    protected DecoderInputBuffer createInputBuffer() {
        return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
    }

    @Override
    protected VvdecDecoderException createUnexpectedDecodeException(Throwable error) {
        return new VvdecDecoderException("Unexpected decode error", error);
    }

    @Override
    protected void releaseOutputBuffer(VvdecOutputBuffer out) {
        if (out.nativePic != 0 && nativeCtx != 0) {
            NativeVvdec.nativeReleasePicture(nativeCtx, out.nativePic);
            out.nativePic = 0;
        }
        super.releaseOutputBuffer(out);
    }

    @Override
    public void release() {
        if (nativeCtx != 0) {
            NativeVvdec.nativeSetSurface(nativeCtx, null);
        }
        super.release();
        if (nativeCtx != 0) {
            NativeVvdec.nativeClose(nativeCtx);
            nativeCtx = 0;
        }
    }

    @Override
    protected VvdecDecoderException sendInput(DecoderInputBuffer in, boolean reset) {
        if (nativeCtx == 0) return new VvdecDecoderException("Decoder released");
        if (reset) {
            NativeVvdec.nativeFlush(nativeCtx);
            eosSignaled = false;
            // A flush drops the decoder's state, parameter sets included, so they must be
            // re-sent before the next sample.
            csdSent = false;
        }

        // Parameter sets first, or slices arrive with no active SPS and are all rejected.
        VvdecDecoderException csdError = sendCsdIfNeeded();
        if (csdError != null) return csdError;

        if (in.isEndOfStream()) {
            // From here on the native side flushes vvdec (vvdec_flush) to drain what it holds.
            NativeVvdec.nativeSignalEof(nativeCtx);
            eosSignaled = true;
            return null;
        }
        if (in.data == null) return new VvdecDecoderException("Input buffer has no data");

        // Always enqueue. The caller has already dequeued this buffer, so declining it would drop
        // the packet rather than defer it. The native side never refuses input.
        int rc = NativeVvdec.nativeQueueInput(
                nativeCtx, in.data, in.data.position(), in.data.remaining(), in.timeUs);
        if (rc != 0) {
            // Our JNI returns 0 on success, negative errno otherwise.
            return new VvdecDecoderException("nativeQueueInput failed: " + rc);
        }
        return null;
    }

    @Override
    protected boolean fillOutput(VvdecOutputBuffer out) throws VvdecDecoderException {
        if (nativeCtx == 0) return false;
        int[] wh = new int[2];
        long[] pts = new long[1];
        long h = NativeVvdec.nativeDequeueFrame(nativeCtx, wh, pts);
        if (wh[0] == -1) throw new VvdecDecoderException("vvdec dequeue failed: " + wh[1]);
        if (h != 0) {
            out.mode = C.VIDEO_OUTPUT_MODE_SURFACE_YUV;
            out.timeUs = pts[0];
            out.width = wh[0];
            out.height = wh[1];
            out.format = inputFormat;
            out.nativePic = h;
            return true;
        }
        // Nothing left. Only once vvdec is drained does end of stream actually hold; reporting it
        // while pictures are still held would truncate the tail of the clip.
        if (eosSignaled) {
            out.addFlag(FLAG_END_OF_STREAM);
            out.timeUs = 0;
            return true;
        }
        return false;
    }

    /** Called by the renderer to blit the decoded frame to a Surface. */
    void renderToSurface(VvdecOutputBuffer out) throws VvdecDecoderException {
        if (nativeCtx == 0 || out.nativePic == 0) return;
        int rc = NativeVvdec.nativeRenderToSurface(nativeCtx, out.nativePic);
        if (rc < 0) {
            throw new VvdecDecoderException("nativeRenderToSurface failed: " + rc);
        }
    }

    // Get the vvdec decoder version string (e.g., "3.0.0").
    public static native String vvdecGetVersion();

    /*// Creates a decoder context; returns 0 on failure.
    public static native long nativeCreate(int threads);

    // Flushes decoder state (drains/clears internal queues).
    public static native void nativeFlush(long ctx);

    // Destroys the decoder context and frees resources.
    public static native void nativeClose(long ctx);

    public static native boolean nativeHasCapacity(long ctx);
    public static native void    nativeSignalEof(long ctx);

    // Queues one compressed sample (direct ByteBuffer required).
    // Returns 0 on success; negative errno on error (e.g., -22 for EINVAL).
    public static native int nativeQueueInput(
        long ctx, ByteBuffer buffer, int offset, int size, long ptsUs);

    // Attempts to dequeue a decoded frame.
    // Returns 0 if no frame yet; otherwise a non-zero native handle.
    // outWidthHeight[0]=w, [1]=h; outPtsUs[0]=pts.
    public static native long nativeDequeueFrame(
        long ctx, int[] outWidthHeight, long[] outPtsUs);

    // Renders a decoded frame to the current Surface (YV12 blit in JNI).
    // Returns 0 on success; negative on error.
    public static native int nativeRenderToSurface(long ctx, long nativePic);

    // Releases a previously dequeued native picture handle.
    public static native void nativeReleasePicture(long ctx, long nativePic);


    // Binds/unbinds the output Surface (cached as ANativeWindow in JNI).
    public static native void nativeSetSurface(long handle, Surface surface);*/
}
