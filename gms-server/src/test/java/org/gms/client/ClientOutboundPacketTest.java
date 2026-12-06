package org.gms.client;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultEventLoop;
import io.netty.channel.EventLoop;
import io.netty.channel.local.LocalChannel;
import org.gms.net.packet.Packet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientOutboundPacketTest {
    @Test
    void aVirtualThreadCanEnqueueWhileTheEventLoopIsWriting() throws Exception {
        Packet first = () -> new byte[]{1};
        Packet second = () -> new byte[]{2};
        var writing = new CountDownLatch(1);
        var resumeWrite = new CountDownLatch(1);
        var written = new ArrayList<Packet>();
        var channel = new LocalChannel();
        var eventLoop = new DefaultEventLoop();

        try {
            channel.pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise)
                        throws InterruptedException {
                    if (message == first) {
                        writing.countDown();
                        resumeWrite.await();
                    }
                    written.add((Packet) message);
                    promise.setSuccess();
                }
            });
            eventLoop.register(channel).sync();
            Client client = connectedClient(channel);
            client.sendPacket(first);
            writing.await();

            var characterMonitor = new Object();
            var send = new FutureTask<Void>(() -> {
                synchronized (characterMonitor) {
                    client.sendPacket(second);
                }
                return null;
            });
            Thread producer = Thread.ofVirtual().start(send);
            try {
                while (producer.isAlive() && producer.getState() != Thread.State.WAITING) {
                    Thread.onSpinWait();
                }
                assertFalse(producer.isAlive(), "the producer parked before the EventLoop finished writing");
                send.get();
            } finally {
                resumeWrite.countDown();
                producer.join();
            }
            eventLoop.submit(() -> {}).sync();
            assertEquals(List.of(first, second), written);
        } finally {
            resumeWrite.countDown();
            channel.close().syncUninterruptibly();
            eventLoop.shutdownGracefully(0, 0, TimeUnit.NANOSECONDS).syncUninterruptibly();
        }
    }

    @Test
    void aPacketSentFromAnOutboundCallbackIsWrittenBeforeTheCallbackReturns() throws Exception {
        var channel = mock(Channel.class);
        var eventLoop = mock(EventLoop.class);
        when(channel.eventLoop()).thenReturn(eventLoop);
        Client client = connectedClient(channel);
        Packet queued = () -> new byte[]{1};
        Packet inline = () -> new byte[]{2};
        Packet callback = () -> new byte[]{3};
        var written = new ArrayList<Packet>();
        when(channel.writeAndFlush(any(Packet.class))).thenAnswer(invocation -> {
            Packet packet = invocation.getArgument(0);
            written.add(packet);
            if (packet == queued) {
                client.sendPacket(callback);
                assertEquals(List.of(queued, callback), written);
            }
            return null;
        });

        client.sendPacket(queued);
        when(eventLoop.inEventLoop()).thenReturn(true);
        client.sendPacket(inline);
        assertEquals(List.of(queued, callback, inline), written);
    }

    @Test
    void aRejectedSendDoesNotGetWrittenOnRetry() throws Exception {
        var channel = mock(Channel.class);
        var eventLoop = mock(EventLoop.class);
        when(channel.eventLoop()).thenReturn(eventLoop);
        var tasks = new ArrayList<Runnable>();
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            tasks.add(invocation.getArgument(0));
            return null;
        }).when(eventLoop).execute(any(Runnable.class));
        var written = new ArrayList<Packet>();
        when(channel.writeAndFlush(any(Packet.class))).thenAnswer(invocation -> {
            written.add(invocation.getArgument(0));
            return null;
        });

        Client client = connectedClient(channel);
        Packet first = () -> new byte[]{1};
        Packet second = () -> new byte[]{2};
        assertThrows(RejectedExecutionException.class, () -> client.sendPacket(first));
        client.sendPacket(first);
        client.sendPacket(second);
        assertEquals(1, tasks.size());
        tasks.getFirst().run();
        assertEquals(List.of(first, second), written);
    }

    private static Client connectedClient(Channel channel) throws ReflectiveOperationException {
        Client client = Client.createMock();
        var field = Client.class.getDeclaredField("ioChannel");
        field.setAccessible(true);
        field.set(client, channel);
        return client;
    }
}
