// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
final class UploadQr {
    static BitMatrix encode(String address,int size) throws WriterException {
        EnumMap<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN,4);
        hints.put(EncodeHintType.CHARACTER_SET,"UTF-8");
        return new QRCodeWriter().encode(address,BarcodeFormat.QR_CODE,size,size,hints);
    }
}
