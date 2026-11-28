package org.jetzeto.pocketwalkerwear;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class PhoneImportServerTest {
    static void require(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    static int request(String url,byte[] bytes) throws Exception {
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection();
        connection.setConnectTimeout(3000);connection.setReadTimeout(3000);
        if(bytes!=null){connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=connection.getOutputStream()){out.write(bytes);}}
        int result=connection.getResponseCode();connection.disconnect();return result;
    }
    public static void main(String[] args) throws Exception {
        File directory=Files.createTempDirectory(Path.of(args[0]),"phone-import-").toFile();
        AtomicInteger committed=new AtomicInteger();
        PhoneImportServer server=new PhoneImportServer(directory,(file,firmware)->{
            if(!firmware)throw new IOException("Rejected invalid save");
            require(file.length()==49152,"Firmware stream length");
            byte[] data=Files.readAllBytes(file.toPath());require(data[123]==42,"Raw bytes preserved");committed.incrementAndGet();
        });
        String base=server.url("127.0.0.1");
        try {
            require(request(base,null)==200,"Browser page");
            require(request(base.substring(0,base.length()-1),null)==200,"Page without trailing slash");
            byte[] firmware=new byte[49152];firmware[123]=42;
            require(request(base+"firmware",firmware)==200,"Firmware import");
            require(committed.get()==1,"One valid commit");
            require(request(base+"firmware",new byte[5])==400,"Invalid firmware length");
            require(request(base+"save",new byte[20])==400,"Save validation failure");
            URI uri=URI.create(base);
            require(request("http://127.0.0.1:"+uri.getPort()+"/wrong/firmware",firmware)==404,"Incorrect session token");
            try(Socket partial=new Socket("127.0.0.1",uri.getPort())) {
                partial.getOutputStream().write(("POST "+uri.getPath()+"firmware HTTP/1.1\r\nContent-Length: 49152\r\n\r\npartial").getBytes());
            }
            require(request(base,null)==200,"Server recovers from incomplete upload");
            require(committed.get()==1,"Rejected/incomplete requests never committed");
            require(Objects.requireNonNull(directory.list()).length==0,"Temporary uploads removed");
        } finally {server.close();}
        boolean closed=false;try{request(base,null);}catch(IOException error){closed=true;}
        require(closed,"Listener stops on close");
        System.out.println("PASS HTTP upload bytes, file length validation, callback rejection, token check, interrupted upload cleanup and listener shutdown");
    }
}
