// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** One short-lived, token-protected LAN session. No arbitrary filesystem paths. */
final class PhoneImportServer implements AutoCloseable {
    interface Importer { void commit(File file, boolean firmware) throws Exception; }
    private final ServerSocket listener;
    private final File directory;
    private final Importer importer;
    private final Object gate=new Object();
    private final String token=UUID.randomUUID().toString().replace("-","").substring(0,8);
    private final long deadline=System.currentTimeMillis()+180000;
    private volatile boolean closed;
    private volatile Socket active;
    private final Thread worker;
    PhoneImportServer(File directory,Importer importer) throws IOException {
        this.directory=directory;this.importer=importer;
        listener=new ServerSocket();
        listener.bind(new InetSocketAddress(InetAddress.getByAddress(new byte[]{0,0,0,0}),0));
        listener.setSoTimeout(1000);
        worker=new Thread(this::serve,"phone-import");worker.start();
    }
    String url(String address) {return "http://"+address+":"+listener.getLocalPort()+"/"+token+"/";}
    private void serve() {
        while(!closed && System.currentTimeMillis()<deadline) {
            try(Socket socket=listener.accept()) {
                active=socket;socket.setSoTimeout(5000);handle(socket);
            } catch(SocketTimeoutException ignored) {} catch(Exception ignored) {}
            finally {active=null;}
        }
        close();
    }
    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        int c;
        while((c=input.read())!=-1) {
            if(c=='\n')return bytes.toString(StandardCharsets.US_ASCII.name()).replace("\r","");
            if(bytes.size()>=4096)throw new IOException("Header too long");bytes.write(c);
        }
        throw new EOFException("Incomplete header");
    }
    private void handle(Socket socket) throws IOException {
        InputStream input=new BufferedInputStream(socket.getInputStream());
        String[] request=line(input).split(" ");
        if(request.length!=3)return;
        long length=-1;int headerSize=0;
        while(true) {
            String header=line(input);if(header.isEmpty())break;
            headerSize+=header.length();if(headerSize>16384)throw new IOException("Headers too long");
            int split=header.indexOf(':');if(split<0)continue;
            String key=header.substring(0,split).trim(),value=header.substring(split+1).trim();
            if(key.equalsIgnoreCase("Content-Length")) {
                if(length!=-1)throw new IOException("Duplicate length");
                try{length=Long.parseLong(value);}catch(NumberFormatException error){throw new IOException("Invalid length");}
            }
            if(key.equalsIgnoreCase("Transfer-Encoding")) {reply(socket,400,"text/plain","Chunked upload unsupported");return;}
        }
        String base="/"+token+"/";
        if(request[0].equals("GET") && request[1].equals("/"+token)) {reply(socket,200,"text/html; charset=utf-8",PAGE);return;}
        if(!request[1].startsWith(base)) {reply(socket,404,"text/plain","Not found");return;}
        String route=request[1].substring(base.length());
        if(request[0].equals("GET") && route.isEmpty()) {reply(socket,200,"text/html; charset=utf-8",PAGE);return;}
        if(!request[0].equals("POST") || (!route.equals("firmware") && !route.equals("save"))) {reply(socket,404,"text/plain","Not found");return;}
        boolean firmware=route.equals("firmware");
        if(length<=0 || length>64*1024*1024 || (firmware && length!=49152)) {reply(socket,400,"text/plain",firmware?"Firmware must be exactly 48 KiB":"Choose a save up to 64 MiB");return;}
        File temp=File.createTempFile("phone-import-",".tmp",directory);
        try {
            try(OutputStream output=new FileOutputStream(temp)) {
                byte[] buffer=new byte[8192];long remaining=length;
                while(remaining>0) {
                    if(closed || System.currentTimeMillis()>=deadline)throw new IOException("Session ended");
                    int count=input.read(buffer,0,(int)Math.min(buffer.length,remaining));
                    if(count<0)throw new EOFException("Upload interrupted");output.write(buffer,0,count);remaining-=count;
                }
            }
            synchronized(gate) {
                if(closed)throw new IOException("Session ended");
                importer.commit(temp,firmware);
            }
            reply(socket,200,"text/plain",firmware?"Firmware imported. You can now upload your save.":"Save imported. Tap Done on the watch, then Menu > Start walker.");
        } catch(Exception error) {reply(socket,400,"text/plain","Import failed: "+error.getMessage());}
        finally {if(temp.exists())temp.delete();}
    }
    private static void reply(Socket socket,int status,String type,String body) throws IOException {
        byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
        OutputStream output=socket.getOutputStream();
        output.write(("HTTP/1.1 "+status+" Response\r\nContent-Type: "+type+"\r\nContent-Length: "+bytes.length+"\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        output.write(bytes);output.flush();
    }
    @Override public void close() {
        synchronized(gate) {closed=true;}
        try{listener.close();}catch(IOException ignored){}
        Socket socket=active;if(socket!=null)try{socket.close();}catch(IOException ignored){}
    }
    private static final String PAGE="<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'><title>PocketWalker Wear import</title>"
        +"<style>body{font:18px sans-serif;max-width:560px;margin:30px auto;padding:20px;background:#101820;color:#eef}button{padding:14px;margin:15px 0}input{max-width:100%}section{margin:25px 0}#status{white-space:pre-wrap}</style>"
        +"<h1>PocketWalker Wear</h1><p>Upload private copies to your watch. Keep this watch screen open. The session lasts three minutes.</p>"
        +"<section><h2>1. Firmware</h2><input type='file' id='firmware'><br><button onclick=\"upload('firmware')\">Upload 48 KiB firmware</button></section>"
        +"<section><h2>2. Save (optional)</h2><input type='file' id='save'><br><button onclick=\"upload('save')\">Upload .pwsav / EEPROM</button></section><p id='status'></p>"
        +"<script>async function upload(kind){const f=document.getElementById(kind).files[0],s=document.getElementById('status');if(!f){s.textContent='Choose a file first';return}"
        +"if((kind==='firmware'&&f.size!==49152)||f.size>67108864){s.textContent='Check file size: firmware must be exactly 48 KiB; saves at most 64 MiB';return}"
        +"document.querySelectorAll('button').forEach(b=>b.disabled=true);s.textContent='Uploading…';try{const path=location.pathname.endsWith('/')?location.pathname:location.pathname+'/';const r=await fetch(path+kind,{method:'POST',body:f});s.textContent=await r.text()}catch(e){s.textContent='Connection lost. Keep the watch open on the same Wi-Fi and reopen its address.'}finally{document.querySelectorAll('button').forEach(b=>b.disabled=false)}}</script>";
}
