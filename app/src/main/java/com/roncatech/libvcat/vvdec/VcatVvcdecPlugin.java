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

import com.roncatech.vcat.decoder_plugin_api.RendererConfig;
import android.content.Context;
import android.os.Handler;

import androidx.media3.exoplayer.Renderer;
import androidx.media3.decoder.DecoderException;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import com.roncatech.vcat.decoder_plugin_api.ContainerParser;
import com.roncatech.vcat.decoder_plugin_api.VcatDecoder;

import java.util.Collections;
import java.util.List;

/**
 * vcat-d VVC/H.266 decoder plugin (vvdec) on the {@link VcatDecoder} SPI. VVC arrives in MP4
 * ({@code vvc1}/{@code vvi1} sample entries with {@code vvcC}), which Media3's MP4 extractor parses
 * natively (MIME {@code video/vvc}, parameter sets with start codes in
 * {@code Format.initializationData}), so this plugin needs no container parser of its own.
 */
public class VcatVvcdecPlugin implements VcatDecoder {

    /** No container parser: MP4 is parsed by Media3 (plugin API 2.0.0 removed the MP4 hook). */
    @Override
    public List<ContainerParser> getSupportedContainerParsers() {
        return Collections.emptyList();
    }

    @Override
    public String getId() {
        return "vcat.vvdec";
    }

    @Override
    public String getDisplayName() {
        return getId() + "-" + getVersion();
    }

    @Override
    public String getVersion() {
        // Bump as you ship new builds
        return NativeVvdec.vvdecGetVersion();
    }

    @Override
    public String getMimeType() {
        return mimeType;
    }

    public static final String mimeType = "video/vvc";

    @Override
    public Renderer createVideoRenderer(
            Context context,
            long allowedJoiningTimeMs,
            Handler eventHandler,
            VideoRendererEventListener eventListener,
            RendererConfig config
    ) throws DecoderException {
        // threads is required by SPI (>=1). tileThreads fixed to 4 per your note.
        VvdecProvider vvdec = new VvdecProvider(config);
        if (vvdec.isAvailable(context)) {
            return vvdec.build(allowedJoiningTimeMs, eventHandler, eventListener);
        }
        throw new DecoderException("Unable to build 'vcat-vvdec' renderer");
    }
}
