// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include <atomic>
#include <chrono>
#include <functional>
#include <string>
#include <vector>
#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#else
#include <arpa/inet.h>
#include <fcntl.h>
#include <netinet/tcp.h>
#include <sys/socket.h>
#include <unistd.h>
#include <cerrno>
#endif

class TcpClient {
    using Clock=std::chrono::steady_clock;
#ifdef _WIN32
    using Socket=SOCKET;
    static constexpr Socket Invalid=INVALID_SOCKET;
    static void Close(Socket fd) { closesocket(fd); }
    static bool Again() { return WSAGetLastError()==WSAEWOULDBLOCK; }
#else
    using Socket=int;
    static constexpr Socket Invalid=-1;
    static void Close(Socket fd) { close(fd); }
    static bool Again() { return errno==EAGAIN || errno==EWOULDBLOCK; }
#endif
    Socket socket_=Invalid,listener_=Invalid;
    bool hosting_=false;
    std::string host_,expectedPeer_="*";
    int port_=8081;
    Clock::time_point retry_{},deadline_{},lastTx_{};
    Clock::time_point lastTraffic_{};
    std::vector<char> pending_;
    void Drop() {
        if(socket_!=Invalid) Close(socket_);
        socket_=Invalid; pending_.clear(); status=hosting_?4:(host_.empty()?0:3);
        retry_=Clock::now()+std::chrono::seconds(1);
    }
public:
    static bool Nonblocking(Socket fd) {
#ifdef _WIN32
        u_long value=1; return ioctlsocket(fd,FIONBIO,&value)==0;
#else
        return fcntl(fd,F_SETFL,O_NONBLOCK)==0;
#endif
    }
    // 0 disconnected; 1 connecting; 2 connected; 3 retrying;
    // 4 listening for peer; 5 cannot listen.

    std::atomic<int> status{0};
    bool RecentlyActive() const {return status==2 && Clock::now()-lastTraffic_<std::chrono::seconds(2);}
    ~TcpClient() { if(socket_!=Invalid) Close(socket_); if(listener_!=Invalid)Close(listener_); }
    void Configure(std::string host,int port) {
        hosting_=false;
        if(listener_!=Invalid){Close(listener_);listener_=Invalid;}
        host_=std::move(host); port_=port; Drop(); retry_={};
    }
    void Host(int port,const std::string& expectedPeer="*") {
        Configure("",port); hosting_=true;expectedPeer_=expectedPeer;
        listener_=::socket(AF_INET,SOCK_STREAM,0);
        if(listener_==Invalid){status=5;return;}
        int one=1;
#ifdef _WIN32
        setsockopt(listener_,SOL_SOCKET,SO_EXCLUSIVEADDRUSE,reinterpret_cast<const char*>(&one),sizeof(one));
#else
        setsockopt(listener_,SOL_SOCKET,SO_REUSEADDR,reinterpret_cast<const char*>(&one),sizeof(one));
#endif
        sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_ANY);address.sin_port=htons(port);
        if(!Nonblocking(listener_) || bind(listener_,reinterpret_cast<sockaddr*>(&address),sizeof(address))!=0 || listen(listener_,4)!=0){
            Close(listener_);listener_=Invalid;status=5;return;
        }
        status=4;
    }
    int ListeningPort() const {
        sockaddr_in address{};
#ifdef _WIN32
        int size=sizeof(address);
#else
        socklen_t size=sizeof(address);
#endif
        return listener_!=Invalid && getsockname(listener_,reinterpret_cast<sockaddr*>(&address),&size)==0?ntohs(address.sin_port):0;
    }
    void SendByte(uint8_t byte) {
        if(status!=2) return;
        if(pending_.size()>=4096) { Drop(); return; }
        pending_.push_back(static_cast<char>(byte)); lastTx_=Clock::now();
    }
    void Poll(const std::function<void(uint8_t)>& receive) {
        if(hosting_) {
            if(listener_==Invalid)return;
            // Keep one active peer and reject extra connections without
            // replacing a walker in the middle of an exchange.
            for(int i=0;i<4;++i){
                sockaddr_in remote{};
#ifdef _WIN32
                int remoteSize=sizeof(remote);
#else
                socklen_t remoteSize=sizeof(remote);
#endif
                Socket candidate=accept(listener_,reinterpret_cast<sockaddr*>(&remote),&remoteSize);
                if(candidate==Invalid)break;
                in_addr expected{};
                const bool permitted=expectedPeer_=="*" || (inet_pton(AF_INET,expectedPeer_.c_str(),&expected)==1 && expected.s_addr==remote.sin_addr.s_addr);
                if(!permitted || socket_!=Invalid || !Nonblocking(candidate)){Close(candidate);continue;}
                socket_=candidate;int one=1;
                setsockopt(socket_,IPPROTO_TCP,TCP_NODELAY,reinterpret_cast<const char*>(&one),sizeof(one));
                status=2;
            }
            if(socket_==Invalid)return;
        } else if(host_.empty()) return;
        const auto now=Clock::now();
        if(socket_==Invalid) {
            if(now<retry_) return;
            sockaddr_in address{}; address.sin_family=AF_INET; address.sin_port=htons(port_);
            if(inet_pton(AF_INET,host_.c_str(),&address.sin_addr)!=1) { Drop(); return; }
            socket_=::socket(AF_INET,SOCK_STREAM,0);
            if(socket_==Invalid) { Drop(); return; }
#ifdef _WIN32
            u_long nonblock=1;
            if(ioctlsocket(socket_,FIONBIO,&nonblock)!=0) { Drop(); return; }
#else
            if(fcntl(socket_,F_SETFL,O_NONBLOCK)<0) { Drop(); return; }
#endif
            int one=1;
            setsockopt(socket_,IPPROTO_TCP,TCP_NODELAY,reinterpret_cast<const char*>(&one),sizeof(one));
            status=1; deadline_=now+std::chrono::seconds(3);
            const int result=::connect(socket_,reinterpret_cast<sockaddr*>(&address),sizeof(address));
            if(result==0) status=2;
#ifdef _WIN32
            else if(!Again()) { Drop(); return; }
#else
            else if(errno!=EINPROGRESS) { Drop(); return; }
#endif
        }
        if(status==1) {
            fd_set writes,errors; FD_ZERO(&writes); FD_ZERO(&errors);
            FD_SET(socket_,&writes); FD_SET(socket_,&errors); timeval timeout{};
            const int ready=select(static_cast<int>(socket_+1),nullptr,&writes,&errors,&timeout);
            if(ready<0 || FD_ISSET(socket_,&errors) || now>deadline_) { Drop(); return; }
            if(!FD_ISSET(socket_,&writes)) return;
            int error=0;
#ifdef _WIN32
            int size=sizeof(error);
#else
            socklen_t size=sizeof(error);
#endif
            if(getsockopt(socket_,SOL_SOCKET,SO_ERROR,reinterpret_cast<char*>(&error),&size)<0 || error) { Drop(); return; }
            status=2;
        }
        if(!pending_.empty() && now-lastTx_>=std::chrono::milliseconds(5)) {
#ifdef _WIN32
            const int flags=0;
#else
            const int flags=MSG_NOSIGNAL;
#endif
            const int sent=send(socket_,pending_.data(),static_cast<int>(pending_.size()),flags);
            if(sent>0) {pending_.erase(pending_.begin(),pending_.begin()+sent);lastTraffic_=now;}
            else if(sent==0 || !Again()) { Drop(); return; }
        }
        char bytes[256];
        for(int i=0;i<8;++i) {
            const int count=recv(socket_,bytes,sizeof(bytes),0);
            if(count==0 || (count<0 && !Again())) { Drop(); return; }
            if(count<0) break;
            lastTraffic_=now;
            for(int j=0;j<count;++j) receive(static_cast<uint8_t>(bytes[j]));
        }
    }
};
