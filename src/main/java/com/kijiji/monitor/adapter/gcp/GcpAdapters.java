package com.kijiji.monitor.adapter.gcp;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.api.gax.grpc.GrpcTransportChannel;
import com.google.api.gax.rpc.FixedTransportChannelProvider;
import com.google.api.gax.rpc.TransportChannelProvider;
import com.google.cloud.NoCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import com.google.cloud.pubsub.v1.*;
import com.google.protobuf.ByteString;
import com.google.pubsub.v1.*;
import com.kijiji.monitor.domain.Model.Alert;
import com.kijiji.monitor.domain.Model.Listing;
import com.kijiji.monitor.domain.Model.SavedQuery;
import com.kijiji.monitor.port.Ports.AlertHandler;
import com.kijiji.monitor.port.Ports.AlertQueue;
import com.kijiji.monitor.port.Ports.ListingStream;
import com.kijiji.monitor.port.Ports.Telemetry;
import com.kijiji.monitor.port.Ports.SavedQueries;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** GCP adapters pointed at floci-gcp (the local GCP emulator) via PUBSUB_EMULATOR_HOST / FIRESTORE_EMULATOR_HOST. */
public final class GcpAdapters {
    private GcpAdapters() {}

    static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /** Listing events over Pub/Sub: publish to topic, subscribe through a streaming pull subscription. */
    public static final class PubSubStream implements ListingStream {
        private final TransportChannelProvider channel;
        private final TopicName topic;
        private final ProjectSubscriptionName sub;
        private final Publisher publisher;

        public PubSubStream(String project, String host) throws Exception {
            ManagedChannel ch = ManagedChannelBuilder.forTarget(host).usePlaintext().build();
            channel = FixedTransportChannelProvider.create(GrpcTransportChannel.create(ch));
            topic = TopicName.of(project, "listing-events");
            sub = ProjectSubscriptionName.of(project, "listing-monitor");
            var admin = TopicAdminSettings.newBuilder().setTransportChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
            try (var t = TopicAdminClient.create(admin)) {
                try { t.createTopic(topic); } catch (com.google.api.gax.rpc.AlreadyExistsException ignored) {}
            }
            var subAdmin = SubscriptionAdminSettings.newBuilder().setTransportChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
            try (var s = SubscriptionAdminClient.create(subAdmin)) {
                try { s.createSubscription(sub, topic, PushConfig.getDefaultInstance(), 10); }
                catch (com.google.api.gax.rpc.AlreadyExistsException ignored) {}
            }
            publisher = Publisher.newBuilder(topic).setChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
        }

        @Override public void publish(Listing l) {
            try {
                publisher.publish(PubsubMessage.newBuilder().setData(ByteString.copyFromUtf8(JSON.writeValueAsString(l))).build());
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public void subscribe(Consumer<Listing> handler) {
            Subscriber.newBuilder(sub, (MessageReceiver) (msg, ack) -> {
                try { handler.accept(JSON.readValue(msg.getData().toStringUtf8(), Listing.class)); ack.ack(); }
                catch (Exception e) { ack.nack(); }
            }).setChannelProvider(channel).setCredentialsProvider(NoCredentialsProvider.create()).build().startAsync();
        }
    }


    /**
     * Alert queue over Pub/Sub: main topic with a dead-letter topic after 5 delivery attempts. A handler exception nacks,
     * Pub/Sub redelivers, and what lands in the dead-letter subscription is counted as notifications.dead.
     */
    public static final class PubSubAlertQueue implements AlertQueue {
        private final TransportChannelProvider channel;
        private final TopicName topic, dead;
        private final ProjectSubscriptionName sub, deadSub;
        private final Publisher publisher;
        private final Telemetry telemetry;

        public PubSubAlertQueue(String project, String host, Telemetry telemetry) throws Exception {
            this.telemetry = telemetry;
            ManagedChannel ch = ManagedChannelBuilder.forTarget(host).usePlaintext().build();
            channel = FixedTransportChannelProvider.create(GrpcTransportChannel.create(ch));
            topic = TopicName.of(project, "alert-notifications");
            dead = TopicName.of(project, "alert-notifications-dlq");
            sub = ProjectSubscriptionName.of(project, "alert-dispatcher");
            deadSub = ProjectSubscriptionName.of(project, "alert-dlq-monitor");
            var topicAdmin = TopicAdminSettings.newBuilder().setTransportChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
            try (var t = TopicAdminClient.create(topicAdmin)) {
                for (var tn : List.of(topic, dead)) try { t.createTopic(tn); } catch (com.google.api.gax.rpc.AlreadyExistsException ignored) {}
            }
            var subAdmin = SubscriptionAdminSettings.newBuilder().setTransportChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
            try (var s = SubscriptionAdminClient.create(subAdmin)) {
                try { s.createSubscription(deadSub, dead, PushConfig.getDefaultInstance(), 10); }
                catch (com.google.api.gax.rpc.AlreadyExistsException ignored) {}
                var main = Subscription.newBuilder().setName(sub.toString()).setTopic(topic.toString()).setAckDeadlineSeconds(10)
                        .setDeadLetterPolicy(DeadLetterPolicy.newBuilder().setDeadLetterTopic(dead.toString()).setMaxDeliveryAttempts(5)).build();
                try { s.createSubscription(main); }
                catch (com.google.api.gax.rpc.AlreadyExistsException ignored) {}
            }
            publisher = Publisher.newBuilder(topic).setChannelProvider(channel)
                    .setCredentialsProvider(NoCredentialsProvider.create()).build();
            Subscriber.newBuilder(deadSub, (MessageReceiver) (msg, ack) -> { telemetry.count("notifications.dead"); ack.ack(); })
                    .setChannelProvider(channel).setCredentialsProvider(NoCredentialsProvider.create()).build().startAsync();
        }

        @Override public void publish(Alert a) {
            try {
                publisher.publish(PubsubMessage.newBuilder().setData(ByteString.copyFromUtf8(JSON.writeValueAsString(a))).build());
                telemetry.count("notifications.published");
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public void subscribe(AlertHandler handler) {
            Subscriber.newBuilder(sub, (MessageReceiver) (msg, ack) -> {
                try { handler.accept(JSON.readValue(msg.getData().toStringUtf8(), Alert.class)); ack.ack(); }
                catch (Exception e) { ack.nack(); }
            }).setChannelProvider(channel).setCredentialsProvider(NoCredentialsProvider.create()).build().startAsync();
        }
    }

    /** Saved queries per user in Firestore. Document = indexed fields + the full record as JSON. */
    public static final class FirestoreSavedQueries implements SavedQueries {
        private final Firestore db;
        private static final String COL = "savedQueries";

        public FirestoreSavedQueries(String project, String host) {
            db = FirestoreOptions.newBuilder().setProjectId(project).setHost(host)
                    .setCredentials(NoCredentials.getInstance()).build().getService();
        }

        @Override public void save(SavedQuery q) {
            try {
                db.collection(COL).document(q.id()).set(Map.of("userId", q.userId(), "active", q.active(),
                        "createdAt", q.createdAt().toString(), "json", JSON.writeValueAsString(q))).get();
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public List<SavedQuery> byUser(String u) { return read(db.collection(COL).whereEqualTo("userId", u)); }
        @Override public List<SavedQuery> active() { return read(db.collection(COL).whereEqualTo("active", true)); }

        @Override public boolean delete(String u, String id) {
            try {
                var doc = db.collection(COL).document(id).get().get();
                if (!doc.exists() || !u.equals(doc.getString("userId"))) return false;
                db.collection(COL).document(id).delete().get();
                return true;
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public boolean updateCriteria(String u, String id, com.kijiji.monitor.domain.Model.Criteria c) {
            try {
                var ref = db.collection(COL).document(id);
                return db.runTransaction(tx -> {
                    var doc = tx.get(ref).get();
                    if (!doc.exists() || !u.equals(doc.getString("userId"))) return false;
                    SavedQuery q = JSON.readValue(doc.getString("json"), SavedQuery.class);
                    var updated = new SavedQuery(q.id(), q.userId(), q.name(), q.raw(), c, q.rankerId(), q.createdAt(), q.active());
                    tx.update(ref, "json", JSON.writeValueAsString(updated)); // fails if the doc vanished: never inserts
                    return true;
                }).get();
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        private List<SavedQuery> read(com.google.cloud.firestore.Query q) {
            try {
                return q.get().get().getDocuments().stream().map(d -> {
                    try { return JSON.readValue(d.getString("json"), SavedQuery.class); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }).sorted(java.util.Comparator.comparing(SavedQuery::createdAt).reversed()).toList();
            } catch (Exception e) { throw new RuntimeException(e); }
        }
    }
}
