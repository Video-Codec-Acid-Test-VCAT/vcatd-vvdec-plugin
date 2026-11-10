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

import org.junit.Test;
import com.roncatech.libvcat.decoder.VideoConfiguration;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/**
 * Parses the vvcC records lifted out of two real encodes, to find why one plays and one does not.
 *
 * vvcC_old  — plays correctly; num_bytes_constraint_info = 1
 * vvcC_new  — black screen, vvdec rejects every packet; num_bytes_constraint_info = 12
 */
public class VvcCRealFileTest {

    private static byte[] load(String name) throws Exception {
        try (InputStream in = VvcCRealFileTest.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("missing resource " + name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void report(String name) throws Exception {
        byte[] data = load(name);
        System.out.println("=== " + name + " (" + data.length + " bytes)");
        try {
            VideoConfiguration cfg = VvcVideoCfgParser.parseStsd(data);
            if (cfg == null) {
                System.out.println("    parseStsd returned NULL");
                return;
            }
            System.out.println("    width=" + cfg.width + " height=" + cfg.height
                    + " nalLen=" + cfg.nalUnitLengthFieldLength
                    + " initData=" + (cfg.initializationData == null
                            ? "null" : cfg.initializationData.size() + " entries"));
            if (cfg.initializationData != null) {
                for (byte[] b : cfg.initializationData) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < Math.min(b.length, 12); i++) sb.append(String.format("%02x ", b[i]));
                    System.out.println("      nal " + b.length + "B: " + sb);
                }
            }
        } catch (Throwable t) {
            System.out.println("    THREW " + t.getClass().getName() + ": " + t.getMessage());
        }
    }

    @Test public void parseBoth() throws Exception {
        report("vvcC_old.bin");
        report("vvcC_new.bin");
    }
}
