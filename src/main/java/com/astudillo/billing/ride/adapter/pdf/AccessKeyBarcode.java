package com.astudillo.billing.ride.adapter.pdf;

import com.astudillo.billing.numbering.domain.AccessKey;
import com.astudillo.billing.ride.application.RideRenderFailure;
import com.google.zxing.*;
import com.google.zxing.oned.Code128Writer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import javax.imageio.ImageIO;

/** Optional readable Code 128 symbol containing the exact access key, generated in memory. */
final class AccessKeyBarcode {
    private AccessKeyBarcode(){}
    static String dataUri(String key){
        if(!AccessKey.valid(key))throw new RideRenderFailure(RideRenderFailure.Kind.INVALID_EVIDENCE);
        try{
            var matrix=new Code128Writer().encode(key,BarcodeFormat.CODE_128,900,100,Map.of(EncodeHintType.MARGIN,20));
            var image=new BufferedImage(matrix.getWidth(),matrix.getHeight(),BufferedImage.TYPE_BYTE_BINARY);
            for(int x=0;x<matrix.getWidth();x++)for(int y=0;y<matrix.getHeight();y++)
                image.setRGB(x,y,matrix.get(x,y)?0xff000000:0xffffffff);
            var out=new ByteArrayOutputStream();
            if(!ImageIO.write(image,"png",out))throw new IllegalStateException("PNG codec unavailable.");
            return "data:image/png;base64,"+Base64.getEncoder().encodeToString(out.toByteArray());
        }catch(Exception failure){throw new RideRenderFailure(RideRenderFailure.Kind.RENDER_FAILED);}
    }
}
