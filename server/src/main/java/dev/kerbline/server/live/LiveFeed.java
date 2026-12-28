package dev.kerbline.server.live;

import dev.kerbline.server.dispatch.CourierView;
import dev.kerbline.server.dispatch.CourierViews;
import dev.kerbline.server.live.Subscriber.Message;
import dev.kerbline.server.orders.OrderStore;
import dev.kerbline.server.orders.OrderView;
import dev.kerbline.server.positions.Whereabouts;
import dev.kerbline.server.web.ApiException;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends what has changed to everybody who watches. Changes are collected for a second and then read once for all, so
 * the work does not grow with the number of people.
 */
@Component
class LiveFeed {

    private static final Logger LOG = LoggerFactory.getLogger(LiveFeed.class);

    /** Orders and couriers that are new or different. */
    record Changes(List<OrderView> orders, List<CourierView> couriers) {}

    /** Somebody who watches one order. */
    private record Tracking(long order, AtomicBoolean isNew, Subscriber subscriber) {}

    private static final Message READY = new Message("ready", "{}");

    private final OrderStore orders;
    private final CourierViews couriers;
    private final TrackingViews tracking;
    private final Whereabouts whereabouts;
    private final LiveSettings settings;
    private final JsonMapper json;

    private final Set<Subscriber> dispatchers = ConcurrentHashMap.newKeySet();
    private final Set<Tracking> recipients = ConcurrentHashMap.newKeySet();
    private final Map<Long, String> lastTold = new ConcurrentHashMap<>();
    private final Set<Long> changedOrders = ConcurrentHashMap.newKeySet();
    private final Set<String> changedCouriers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean isAllNew = new AtomicBoolean();

    LiveFeed(
            OrderStore orders,
            CourierViews couriers,
            TrackingViews tracking,
            Whereabouts whereabouts,
            LiveSettings settings,
            JsonMapper json,
            MeterRegistry metrics) {
        this.orders = orders;
        this.couriers = couriers;
        this.tracking = tracking;
        this.whereabouts = whereabouts;
        this.settings = settings;
        this.json = json;
        metrics.gaugeCollectionSize("kerbline.live.dispatchers", List.of(), dispatchers);
        metrics.gaugeCollectionSize("kerbline.live.recipients", List.of(), recipients);
    }

    void orderChanged(String id) {
        changedOrders.add(Long.parseLong(id));
    }

    void courierChanged(String id) {
        changedCouriers.add(id);
    }

    void everythingChanged() {
        isAllNew.set(true);
    }

    /** All changes from now on. {@code ready} comes first, and again if some of them were missed. */
    SseEmitter watchAll() {
        return start(dispatchers.size(), settings.dispatchers(), () -> {
            Subscriber subscriber = new Subscriber(() -> dispatchers.removeIf(Subscriber::isOver));
            subscriber.send(READY);
            dispatchers.add(subscriber);
            return subscriber;
        });
    }

    /** One order, as its recipient sees it. */
    SseEmitter watch(long order) {
        return start(recipients.size(), settings.recipients(), () -> {
            Subscriber subscriber = new Subscriber(
                    () -> recipients.removeIf(each -> each.subscriber().isOver()));
            recipients.add(new Tracking(order, new AtomicBoolean(true), subscriber));
            return subscriber;
        });
    }

    private static SseEmitter start(int present, int most, Supplier<Subscriber> create) {
        if (present >= most) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "busy", "Too many people are watching.");
        }
        return create.get().start();
    }

    @Scheduled(fixedDelayString = "${kerbline.live.every}")
    void tell() {
        tellRecipients();
        if (isAllNew.getAndSet(false)) {
            dispatchers.forEach(subscriber -> subscriber.send(READY));
        }
        Set<Long> newOrders = drain(changedOrders);
        Set<String> newCouriers = drain(changedCouriers);
        newCouriers.addAll(whereabouts.moved());
        if (dispatchers.isEmpty()) {
            return;
        }
        if (newOrders.isEmpty() && newCouriers.isEmpty()) {
            return;
        }
        Changes changes = read(() ->
                new Changes(orders.find(newOrders).stream().map(OrderView::of).toList(), couriers.of(newCouriers)));
        if (changes == null) {
            // They are not lost: everybody loads everything again.
            isAllNew.set(true);
            return;
        }
        Message message = new Message("changes", json.writeValueAsString(changes));
        dispatchers.forEach(subscriber -> subscriber.send(message));
    }

    private void tellRecipients() {
        Set<Long> watched = new HashSet<>();
        recipients.forEach(each -> watched.add(each.order()));
        lastTold.keySet().retainAll(watched);
        for (long order : watched) {
            TrackingView now = read(() -> tracking.of(order).orElse(null));
            if (now == null) {
                continue;
            }
            String text = json.writeValueAsString(now);
            boolean isDifferent = !text.equals(lastTold.put(order, text));
            Message message = new Message("order", text);
            for (Tracking each : recipients) {
                if (each.order() == order && (each.isNew().getAndSet(false) || isDifferent)) {
                    each.subscriber().send(message);
                }
            }
        }
    }

    private static <T> @Nullable T read(Supplier<T> question) {
        try {
            return question.get();
        } catch (DataAccessException | TransactionException e) {
            LOG.warn("Nobody can be told what is new: {}", e.getMessage());
            return null;
        }
    }

    private static <T> Set<T> drain(Set<T> all) {
        Set<T> taken = new HashSet<>(all);
        all.removeAll(taken);
        return taken;
    }

    /** The server waits for open requests before it stops, and these would never end. */
    @EventListener(ContextClosedEvent.class)
    void end() {
        dispatchers.forEach(Subscriber::end);
        recipients.forEach(each -> each.subscriber().end());
    }
}
