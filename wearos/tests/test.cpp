// SPDX-License-Identifier: GPL-3.0-or-later
#include "TcpClient.h"
#include "SaveFile.h"
#include "BuzzerAudio.h"
#include <iostream>
#include <cstring>
#include <thread>

void require(bool ok,const char* message) {if(!ok)throw std::runtime_error(message);}
int main(int argc,char** argv) {
    try {
        require(argc==2,"Supply isolated test directory");
        StepSampleProvider motion;
        motion.SetExternalMode(true);motion.SetExternalSample(17,-24,256);
        auto acceleration=motion.GetSample();
        require(acceleration.x==17 && acceleration.y==-24 && acceleration.z==256,"External accelerometer values reach the emulated sensor");
        require(motion.PulseExternalMotion(),"Hardware motion pulse accepted");
        acceleration=motion.GetSample();
        require(acceleration.x==17 && acceleration.z==256 && motion.ExternalReadCount()==2,"Motion pulse does not manufacture accelerometer steps");
        motion.SetExternalMode(false);acceleration=motion.GetSample();
        require(acceleration.x==0 && acceleration.y==0 && acceleration.z==0,"External motion disables cleanly");
        BuzzerAudio buzzer;
        for(int i=0;i<320;i++)buzzer.Push({0,true});
        auto quiet=buzzer.Read(640);
        require(std::all_of(quiet.begin(),quiet.end(),[](int16_t x){return x==0;}),"Inactive buzzer is silent");
        for(int i=0;i<320;i++)buzzer.Push({1000,true});
        auto loud=buzzer.Read(640);
        const int loudPeak=*std::max_element(loud.begin(),loud.end());
        require(loudPeak>7000 && loudPeak<12000 && *std::min_element(loud.begin(),loud.end())<-7000,"Band-limited buzzer tone with headroom");
        for(int i=0;i<320;i++)buzzer.Push({1000,false});
        auto soft=buzzer.Read(640);
        require(std::abs(*std::max_element(soft.begin(),soft.end())*2-loudPeak)<10,"Half volume buzzer");
        for(int i=0;i<320;i++)buzzer.Push({0,true});
        quiet=buzzer.Read(640);
        require(std::all_of(quiet.begin()+96,quiet.end(),[](int16_t x){return x==0;}),"Buzzer fades to silence");
        for(int i=0;i<12800;i++)buzzer.Push({1000,true});
        require(buzzer.Stats()[1]==3200,"Overflow drops are counted");
        require(buzzer.Read(10000).size()==9600,"Audio queue bounded to upstream Android 300 ms");
        BuzzerAudio spectral;
        for(int i=0;i<960;i++)spectral.Push({7000,true});
        auto tone=spectral.Read(2000);
        auto energy=[&](int frequency){double real=0,imag=0;for(size_t i=320;i<tone.size();++i){double angle=2*3.141592653589793*frequency*(i-320)/32000;real+=tone[i]*std::cos(angle);imag+=tone[i]*std::sin(angle);}return real*real+imag*imag;};
        require(energy(11000)<energy(7000)*.001,"High tone must not alias its third harmonic into 11 kHz");
        const auto dir=std::filesystem::path(argv[1]); std::filesystem::create_directories(dir);
        const auto path=(dir/"roundtrip.pwsav").string();
        PocketWalker original(RomBuffer{}); // Synthetic empty ROM; never executed.
        EepromBuffer eeprom{};
        for(size_t i=0;i<eeprom.size();++i)eeprom[i]=static_cast<uint8_t>(i*7);
        original.SetEepromBuffer(eeprom);
        WearSave::Write(original,path);
        require(WearSave::Read(path).eeprom==eeprom,"EEPROM container roundtrip");
        PocketWalker restored(RomBuffer{}); WearSave::Load(restored,path);
        require(restored.GetEepromBuffer()==eeprom,"Core state/RTC load roundtrip");
        WearSave::Write(restored,path);
        auto broken=dir/"truncated.pwsav";
        {std::ofstream file(broken,std::ios::binary);file.write("PWSAV001EEP1",12);}
        bool rejected=false;try{WearSave::Read(broken.string());}catch(...){rejected=true;}
        require(rejected,"Truncated chunk rejected");
        auto raw=dir/"raw.eeprom";
        {std::ofstream file(raw,std::ios::binary);file.write(reinterpret_cast<char*>(eeprom.data()),eeprom.size());}
        require(WearSave::Read(raw.string()).eeprom==eeprom,"Raw EEPROM import");
        original.SetHostPoll([&]{original.Stop();});
        original.Start(); // First host poll stops before a synthetic firmware can run far.
        // Empty ROM words are H8 NOPs. Desktop batches are one instruction;
        // successive host callbacks must observe a two-byte PC advance.
        PocketWalker polling(RomBuffer{});
        std::vector<uint16_t> positions;
        polling.SetHostPoll([&]{
            std::ostringstream state(std::ios::binary);polling.SaveEmulatorState(state);
            const auto bytes=state.str();uint16_t pc=0;std::memcpy(&pc,bytes.data()+8,sizeof(pc));
            positions.push_back(pc);if(positions.size()==2)polling.Stop();
        });
        polling.Start();
        require(positions.size()==2 && static_cast<uint16_t>(positions[1]-positions[0])==2,"Host network poll occurs after each batch");
#ifdef _WIN32
        WSADATA wsa;require(WSAStartup(MAKEWORD(2,2),&wsa)==0,"Winsock init");
        SOCKET listener=socket(AF_INET,SOCK_STREAM,0);
#else
        int listener=socket(AF_INET,SOCK_STREAM,0);
#endif
        sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
        require(bind(listener,reinterpret_cast<sockaddr*>(&address),sizeof(address))==0,"Test listener bind");
        require(listen(listener,1)==0,"Test listen");
#ifdef _WIN32
        int size=sizeof(address);
#else
        socklen_t size=sizeof(address);
#endif
        require(getsockname(listener,reinterpret_cast<sockaddr*>(&address),&size)==0,"Test port");
        TcpClient client;client.Configure("127.0.0.1",ntohs(address.sin_port));
        std::vector<uint8_t> incoming;
        auto receive=[&](uint8_t value){incoming.push_back(value);};
        auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(2);
        while(client.status!=2 && std::chrono::steady_clock::now()<deadline){client.Poll(receive);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
        require(client.status==2,"TCP client connects");
        auto peer=accept(listener,nullptr,nullptr);
        require(peer>=0,"Accept client");
        require(send(peer,"IR",2,0)==2,"Send test IR bytes");
        while(incoming.size()<2 && std::chrono::steady_clock::now()<deadline){client.Poll(receive);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
        require(incoming==std::vector<uint8_t>{'I','R'},"Receive byte stream");
        client.SendByte(0x5e);client.SendByte(0x42);
        std::this_thread::sleep_for(std::chrono::milliseconds(6));client.Poll(receive);
        char response[2]; require(recv(peer,response,2,0)==2 && response[0]==0x5e && response[1]==0x42,"Transmit accumulated IR bytes");
        client.Configure("",8081);require(client.status==0,"Disconnect clears connection");
#ifdef _WIN32
        closesocket(peer);closesocket(listener);
#else
        close(peer);close(listener);
#endif
        TcpClient host,joiner;
        host.Host(0);const int peerPort=host.ListeningPort();
        require(host.status==4 && peerPort>0,"Peer host listens on an assigned port");
        TcpClient occupied;occupied.Host(peerPort);
        require(occupied.status==5,"Conflicting peer port reports listen failure");
        std::vector<uint8_t> hostBytes,joinBytes;
        auto atHost=[&](uint8_t value){hostBytes.push_back(value);};
        auto atJoin=[&](uint8_t value){joinBytes.push_back(value);};
        auto pump=[&](auto done){
            const auto end=std::chrono::steady_clock::now()+std::chrono::seconds(2);
            while(!done() && std::chrono::steady_clock::now()<end){host.Poll(atHost);joiner.Poll(atJoin);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
            require(done(),"Peer exchange completed before timeout");
        };
        joiner.Configure("127.0.0.1",peerPort);
        pump([&]{return host.status==2 && joiner.status==2;});
        // Raw byte stream matches upstream QtNetworkSystem, including binary
        // zero and 0xff; no handshake or text framing enters emulated IR.
        joiner.SendByte(0);joiner.SendByte(255);host.SendByte(0x42);
        pump([&]{return hostBytes.size()==2 && joinBytes.size()==1;});
        require(hostBytes==std::vector<uint8_t>{0,255} && joinBytes==std::vector<uint8_t>{0x42},"Bidirectional peer IR bytes");
        TcpClient extra;extra.Configure("127.0.0.1",peerPort);
        for(int i=0;i<30;++i){extra.Poll([](uint8_t){});host.Poll(atHost);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
        joiner.SendByte(0x31);pump([&]{return hostBytes.size()==3;});
        require(hostBytes.back()==0x31 && host.status==2,"Extra peer cannot replace active walker");
        extra.Configure("",8081);joiner.Configure("",8081);
        pump([&]{return host.status==4;});
        joiner.Configure("127.0.0.1",peerPort);pump([&]{return host.status==2 && joiner.status==2;});
        joiner.Configure("",8081);pump([&]{return host.status==4;});
        host.Configure("",8081);
        require(host.status==0 && host.ListeningPort()==0,"Disconnect closes peer listener");
        host.Host(peerPort);require(host.status==4,"Peer listener can restart after disconnect");
        host.Host(0,"");const int guardedPort=host.ListeningPort();
        joiner.Configure("127.0.0.1",guardedPort);
        for(int i=0;i<30;++i){joiner.Poll(atJoin);host.Poll(atHost);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
        require(host.status==4,"Unpaired automatic host rejects probes");
        joiner.Configure("",8081);host.Host(0,"127.0.0.2");joiner.Configure("127.0.0.1",host.ListeningPort());
        for(int i=0;i<30;++i){joiner.Poll(atJoin);host.Poll(atHost);std::this_thread::sleep_for(std::chrono::milliseconds(1));}
        require(host.status==4,"Automatic host rejects unexpected address");
        joiner.Configure("",8081);host.Host(0,"127.0.0.1");joiner.Configure("127.0.0.1",host.ListeningPort());
        pump([&]{return host.status==2 && joiner.status==2;});

        std::cout<<"PASS buzzer PCM/silence/volume/fade/buffer bounds, core save/state/RTC, malformed saves, raw EEPROM, per-batch polling and TCP bytes\n";
    } catch(const std::exception& error){std::cerr<<error.what()<<'\n';return 1;}
}
