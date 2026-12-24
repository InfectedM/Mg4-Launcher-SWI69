package com.mg4.launcher.svc;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Time is controlled by a fake queue. The blocked read runs on a separate worker. */
public final class PollLoopTest {
    private static class Queue implements PollLoop.Queue {
        final List<Runnable> tasks = new ArrayList<>();
        long delay;
        public void post(Runnable task, long delayMs) {
            tasks.add(task);
            delay = delayMs;
        }
        public void remove(Runnable task) { tasks.remove(task); }
        Runnable take() { return tasks.remove(0); }
    }

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) throws Exception {
        for (long period : new long[]{500, 1000, 2000, 3000, 10_000}) {
            Queue queue = new Queue();
            CountDownLatch reading = new CountDownLatch(1);
            CountDownLatch resume = new CountDownLatch(1);
            int[] polls = {0};
            PollLoop loop = new PollLoop(queue, () -> {
                polls[0]++;
                reading.countDown();
                try {
                    check(resume.await(3, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return period;
            });
            loop.restart(0);
            Runnable old = queue.take();
            Thread worker = new Thread(old);
            worker.start();
            check(reading.await(3, TimeUnit.SECONDS));
            for (int i = 0; i < 20; i++) {
                loop.stop();
                loop.restart(0);
            }
            resume.countDown();
            worker.join(3000);
            check(!worker.isAlive() && queue.tasks.size() == 1 && queue.delay == 0);
            old.run();
            check(polls[0] == 1);
            queue.take().run();
            check(queue.tasks.size() == 1 && queue.delay == period && polls[0] == 2);
            for (int i = 0; i < 20; i++) loop.restart(0);
            check(queue.tasks.size() == 1 && queue.delay == 0);
            Runnable stale = queue.take();
            loop.stop();
            stale.run();
            check(queue.tasks.isEmpty() && polls[0] == 2);
        }
        System.out.println("Blocked reads, rapid pause/resume, refresh and stop passed");
    }
}
