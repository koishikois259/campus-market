package cn.campusmarket.delivery.domain;

import java.time.Instant;
import java.util.UUID;

public record DeliveryTask(
        UUID orderId,
        long assignee,
        long assignedBy,
        Instant assignedAt,
        Instant pickedAt,
        Instant handedAt,
        Status status) {
    public enum Status {
        ASSIGNED,
        PICKED_UP,
        HANDED_OVER,
        FAILED,
        CLOSED
    }

    public static DeliveryTask assigned(UUID orderId, long assignee, long admin, Instant at) {
        return new DeliveryTask(orderId, assignee, admin, at, null, null, Status.ASSIGNED);
    }

    public DeliveryTask pickUp(Instant at) {
        if (status == Status.PICKED_UP || status == Status.HANDED_OVER) {
            return this;
        }
        require(Status.ASSIGNED);
        return new DeliveryTask(
                orderId, assignee, assignedBy, assignedAt, at, null, Status.PICKED_UP);
    }

    public DeliveryTask handOver(Instant at) {
        if (status == Status.HANDED_OVER) {
            return this;
        }
        require(Status.PICKED_UP);
        return new DeliveryTask(
                orderId, assignee, assignedBy, assignedAt, pickedAt, at, Status.HANDED_OVER);
    }

    public DeliveryTask fail() {
        if (status != Status.ASSIGNED && status != Status.PICKED_UP) {
            throw new IllegalStateException("Task no longer accepts failure reports");
        }
        return new DeliveryTask(
                orderId, assignee, assignedBy, assignedAt, pickedAt, null, Status.FAILED);
    }

    public DeliveryTask close() {
        return new DeliveryTask(
                orderId, assignee, assignedBy, assignedAt, pickedAt, handedAt, Status.CLOSED);
    }

    private void require(Status expected) {
        if (status != expected) {
            throw new IllegalStateException("Delivery task must be " + expected);
        }
    }
}
