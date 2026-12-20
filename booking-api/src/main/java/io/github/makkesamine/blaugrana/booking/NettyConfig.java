package io.github.makkesamine.blaugrana.booking;

import io.netty.channel.ChannelOption;
import org.springframework.boot.reactor.netty.NettyServerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class NettyConfig {

    /**
     * Thousands of browsers can open the live stream at the same moment (the doors of a sale). The default queue of
     * waiting connections is 128: beyond it the system refuses new connections. A larger queue absorbs the rush.
     */
    @Bean
    NettyServerCustomizer connectionQueue() {
        return server -> server.option(ChannelOption.SO_BACKLOG, 4096);
    }
}
