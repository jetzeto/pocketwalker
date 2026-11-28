package org.jetzeto.pocketwalkerwear;
import com.google.zxing.*;
import com.google.zxing.common.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
public class UploadQrTest {
    public static void main(String[] args) throws Exception {
        String address="http://192.0.2.19:32865/3b20d6ea/";
        BitMatrix matrix=UploadQr.encode(address,384);
        for(int size:new int[]{384,285,227,174}) {
            int[] pixels=new int[size*size];
            for(int y=0;y<size;y++)for(int x=0;x<size;x++)pixels[y*size+x]=matrix.get(x*384/size,y*384/size)?0xff000000:0xffffffff;
            BinaryBitmap bitmap=new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(size,size,pixels)));
            Result result=new MultiFormatReader().decode(bitmap);
            if(!result.getText().equals(address))throw new AssertionError("QR address changed at "+size);
        }
        BufferedImage preview=new BufferedImage(432,432,BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D graphics=preview.createGraphics();graphics.setColor(java.awt.Color.BLACK);graphics.fillRect(0,0,432,432);
        int size=285,left=73,top=78;
        for(int y=0;y<size;y++)for(int x=0;x<size;x++)preview.setRGB(left+x,top+y,matrix.get(x*384/size,y*384/size)?0xff000000:0xffffffff);
        graphics.setColor(java.awt.Color.WHITE);graphics.setFont(new java.awt.Font("SansSerif",0,18));graphics.drawString("Scan with phone",145,45);graphics.setFont(new java.awt.Font("SansSerif",0,15));graphics.drawString("Address",100,399);graphics.drawString("Done",285,399);graphics.dispose();
        ImageIO.write(preview,"png",new File(args[0]));
        System.out.println("PASS exact upload URL QR encode/decode at 384, 285, 227 and 174 px; preview generated");
    }
}
