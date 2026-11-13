package cn.campusmarket.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.campusmarket.CampusMarketApplication;
import cn.campusmarket.delivery.application.DeliveryService;
import cn.campusmarket.delivery.domain.DeliveryIssue;
import cn.campusmarket.delivery.domain.DeliveryTask;
import cn.campusmarket.order.application.OrderService;
import cn.campusmarket.order.domain.MarketOrder;
import cn.campusmarket.payment.application.PaymentChannel;
import cn.campusmarket.payment.application.PaymentService;
import cn.campusmarket.payment.domain.PaymentRecord;
import cn.campusmarket.payment.infrastructure.SimulatedPaymentChannel;
import cn.campusmarket.product.application.ProductService;
import cn.campusmarket.product.application.ProductStore;
import cn.campusmarket.product.domain.Product;
import cn.campusmarket.product.domain.ProductDetails;
import cn.campusmarket.product.domain.ReviewDecision;
import cn.campusmarket.product.domain.TradeTerms;
import cn.campusmarket.reservation.application.ReservationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

@EnabledIfEnvironmentVariable(
    named = "CAMPUS_MARKET_TEST_DB_URL",
    matches = "jdbc:mysql://(?:localhost|127\\.0\\.0\\.1):[0-9]+/campus_market_test")
class TradeFlowTest {
  private final TestClock clock = new TestClock();
  private final List<Long> users = new ArrayList<>();
  private final List<UUID> products = new ArrayList<>();
  private ConfigurableApplicationContext app;
  private JdbcTemplate sql;
  private long buyer;
  private long seller;
  private long admin;
  private long courier;
  private long anotherCourier;
  private final AtomicReference<PaymentChannel.Operation> failNext = new AtomicReference<>();

  @BeforeEach
  void start() {
    connect();
    buyer = account();
    seller = account();
    admin = account();
    courier = account();
    anotherCourier = account();
    sql.update("INSERT INTO market_user_role VALUES (?, 'ADMIN')", admin);
    sql.update("INSERT INTO market_user_role VALUES (?, 'DELIVERY_AGENT')", courier);
    sql.update("INSERT INTO market_user_role VALUES (?, 'DELIVERY_AGENT')", anotherCourier);
  }

  private void connect() {
    app = new SpringApplicationBuilder(CampusMarketApplication.class)
        .web(WebApplicationType.NONE)
        .initializers((GenericApplicationContext context) -> {
          context.registerBean(Clock.class, () -> clock, bean -> bean.setPrimary(true));
          context.registerBean("controlledChannel", PaymentChannel.class, () ->
              (order, operation, amount) -> failNext.compareAndSet(operation, null)
                  ? PaymentChannel.Result.FAILED
                  : context.getBean(SimulatedPaymentChannel.class).execute(order, operation, amount),
              bean -> bean.setPrimary(true));
        })
        .run("--spring.datasource.url=" + System.getenv("CAMPUS_MARKET_TEST_DB_URL"),
            "--spring.datasource.username=${CAMPUS_MARKET_TEST_DB_USER}",
            "--spring.datasource.password=${CAMPUS_MARKET_TEST_DB_PASSWORD}");
    sql = app.getBean(JdbcTemplate.class);
  }

  @AfterEach
  void cleanUp() {
    if (app != null && app.isActive()) {
      try {
        for (UUID product : products) {
          String id = product.toString();
          sql.update("""
              DELETE t FROM delivery_task t JOIN market_order o ON o.id = t.order_id
              WHERE o.product_id = ?
              """, id);
          sql.update("""
              DELETE d FROM delivery_issue d JOIN market_order o ON o.id = d.order_id
              WHERE o.product_id = ?
              """, id);
          sql.update("""
              DELETE f FROM simulated_fund_effect f JOIN market_order o ON o.id = f.order_id
              WHERE o.product_id = ?
              """, id);
          sql.update("""
              DELETE p FROM order_payment p JOIN market_order o ON o.id = p.order_id
              WHERE o.product_id = ?
              """, id);
          sql.update("""
              DELETE c FROM order_cancellation c JOIN market_order o ON o.id = c.order_id
              WHERE o.product_id = ?
              """, id);
          sql.update("DELETE FROM market_order WHERE product_id = ?", id);
          sql.update("DELETE FROM market_product_review WHERE product_id = ?", id);
          sql.update("DELETE FROM market_product WHERE id = ?", id);
        }
        users.forEach(id -> sql.update("DELETE FROM market_user WHERE id = ?", id));
      } finally {
        app.close();
      }
    }
  }

  @Test
  void courierCanOnlyOperateOwnPaidTaskAndHandoverDoesNotConfirmReceipt() {
    Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.PLATFORM));
    assertThrows(IllegalStateException.class, () -> deliveries().assign(admin, id, courier));
    payments().beginOnline(buyer, id).orElseThrow();
    payments().applySimulatedResult(id, BigDecimal.TEN, true);
    assertThrows(SecurityException.class, () -> deliveries().assign(seller, id, courier));
    assertThrows(IllegalArgumentException.class, () -> deliveries().assign(admin, id, buyer));
    var task = deliveries().assign(admin, id, courier);
    assertEquals(task, deliveries().assign(admin, id, courier));
    assertThrows(SecurityException.class, () -> deliveries().findTask(anotherCourier, id));
    assertTrue(deliveries().assignedTo(anotherCourier, 10, 0).isEmpty());
    assertThrows(IllegalStateException.class, () -> deliveries().handOver(courier, id));
    assertThrows(IllegalStateException.class, () -> orders().confirmReceipt(buyer, id));
    var picked = deliveries().pickUp(courier, id);
    clock.advance(Duration.ofMinutes(1));
    assertEquals(picked, deliveries().pickUp(courier, id));
    assertEquals(DeliveryTask.Status.HANDED_OVER, deliveries().handOver(courier, id).status());
    assertEquals(MarketOrder.Status.AWAITING_DELIVERY, orders().find(buyer, id).status());
    assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
    assertEquals(0, stock(item).activeTradeCount());
  }

  @Test
  void concurrentAssignmentKeepsOneCourierAndReturnsABusinessRejection() throws Exception {
    var item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, new TradeTerms.Option(
        Optional.empty(), TradeTerms.Delivery.PLATFORM));
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      Future<Boolean> first = pool.submit(() -> tryAssign(start, id, courier));
      Future<Boolean> second = pool.submit(() -> tryAssign(start, id, anotherCourier));
      start.countDown();
      assertTrue(first.get(10, TimeUnit.SECONDS) ^ second.get(10, TimeUnit.SECONDS));
      int firstTasks = deliveries().assignedTo(courier, 10, 0).size();
      int secondTasks = deliveries().assignedTo(anotherCourier, 10, 0).size();
      assertEquals(1, firstTasks + secondTasks);
    } finally {
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  private boolean tryAssign(CountDownLatch start, UUID id, long assignee) throws InterruptedException {
    start.await();
    try {
      deliveries().assign(admin, id, assignee);
      return true;
    } catch (IllegalStateException alreadyAssigned) {
      return false;
    }
  }

  @Test
  void noCourierRequiresBothSidesToAgreeAndKeepsGiftFree() {
    Product item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, new TradeTerms.Option(
        Optional.empty(), TradeTerms.Delivery.PLATFORM));
    var issue = deliveries().reportNoCourier(admin, id, "No available courier");
    assertThrows(SecurityException.class, () -> deliveries().agreeToMeetup(courier, id, issue.id()));
    assertEquals(DeliveryIssue.Resolution.OPEN,
        deliveries().agreeToMeetup(buyer, id, issue.id()).resolution());
    assertThrows(IllegalStateException.class, () -> orders().confirmReceipt(buyer, id));
    assertEquals(DeliveryIssue.Resolution.MEETUP,
        deliveries().agreeToMeetup(seller, id, issue.id()).resolution());
    assertEquals(TradeTerms.Delivery.MEETUP, orders().find(buyer, id).deliveryMethod());
    assertEquals(TradeTerms.Delivery.PLATFORM, orders().find(buyer, id).snapshot().selection().delivery());
    assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
    assertTrue(payments().processPending(id).isEmpty());
  }

  @Test
  void failedPickedUpDeliveryNeedsVerificationAndRefundDoesNotRelistGoods() {
    Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.PLATFORM));
    payments().beginOnline(buyer, id).orElseThrow();
    payments().applySimulatedResult(id, BigDecimal.TEN, true);
    deliveries().assign(admin, id, courier);
    deliveries().pickUp(courier, id);
    var issue = deliveries().reportTaskFailure(courier, id, "Could not reach the buyer");
    assertThrows(IllegalStateException.class, () ->
        deliveries().cancelAfterReview(admin, id, issue.id(), "No return evidence"));
    assertThrows(IllegalStateException.class, () ->
        deliveries().agreeToMeetup(buyer, id, issue.id()));
    assertThrows(SecurityException.class, () ->
        deliveries().verifyGoods(seller, id, issue.id(), DeliveryIssue.GoodsState.RETURNED, "Returned"));
    deliveries().verifyGoods(admin, id, issue.id(), DeliveryIssue.GoodsState.RETURNED, "Returned");
    deliveries().cancelAfterReview(admin, id, issue.id(), "Verified cancellation");
    assertEquals(DeliveryTask.Status.CLOSED, deliveries().findTask(courier, id).status());
    assertThrows(IllegalStateException.class, () -> deliveries().handOver(courier, id));
    assertEquals(PaymentRecord.Work.SUCCEEDED, payments().processPending(id).orElseThrow().refund());
    assertEquals(1, effects(id, "REFUND"));
    assertEquals(0, stock(item).details().availableQuantity());
    assertEquals(0, stock(item).activeTradeCount());
  }

  @Test
  void ordinaryCancellationBeforePickupClosesAnAssignedGiftTask() {
    Product item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item,
        new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM));
    deliveries().assign(admin, id, courier);
    for (int retry = 0; retry < 10; retry++) {
      orders().requestCancellation(buyer, id, "Cannot collect");
    }
    assertEquals(buyer, orders().cancellation(seller, id).orElseThrow().requester());
    assertEquals(DeliveryTask.Status.CLOSED, deliveries().findTask(courier, id).status());
    assertThrows(IllegalStateException.class, () -> deliveries().pickUp(courier, id));
    assertEquals(1, stock(item).details().availableQuantity());
  }

  @Test
  void handedOverMeetupGiftCannotReturnStockThroughOrdinaryCancellation() {
    var item = publish(1, true, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, new TradeTerms.Option(
        Optional.empty(), TradeTerms.Delivery.MEETUP));
    assertThrows(SecurityException.class, () -> orders().recordMeetupHandover(buyer, id));
    orders().recordMeetupHandover(seller, id);
    assertThrows(IllegalStateException.class, () ->
        orders().requestCancellation(buyer, id, "Already received the item"));
    assertEquals(0, stock(item).details().availableQuantity());
    assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, id).status());
  }

  @Test
  void noCourierReleasesUntouchedStockButUnavailableGoodsNeverRelistAutomatically() {
    Product item = publish(2, true, TradeTerms.Confirmation.SKIPPED);
    var option = new TradeTerms.Option(Optional.empty(), TradeTerms.Delivery.PLATFORM);
    UUID first = reserveAndAccept(item, option);
    deliveries().reportNoCourier(admin, first, "No available courier");
    orders().requestCancellation(buyer, first, "Cannot collect");
    assertEquals(DeliveryIssue.Resolution.CANCELLED, deliveries().findIssue(buyer, first).resolution());
    assertEquals(2, stock(item).details().availableQuantity());

    UUID second = reserveAndAccept(item, option);
    var issue = deliveries().reportCannotDeliver(seller, second, "The seller cannot supply the item");
    assertThrows(IllegalStateException.class, () -> orders().requestCancellation(buyer, second, "Cancel"));
    assertThrows(IllegalStateException.class, () -> {
      deliveries().agreeToMeetup(buyer, second, issue.id());
      deliveries().agreeToMeetup(seller, second, issue.id());
    });
    deliveries().cancelAfterReview(admin, second, issue.id(), "Verified unavailable");
    assertEquals(1, stock(item).details().availableQuantity());
    assertEquals(0, stock(item).activeTradeCount());
    assertTrue(payments().processPending(second).isEmpty());
  }

  @Test
  void restoresOneHundredOrdersAndTheirOriginalTermsAndDeadlinesAfterRestart() {
    var fixed = publish(50, false, TradeTerms.Confirmation.SKIPPED);
    var negotiated = publish(50, false, TradeTerms.Confirmation.REQUIRED);
    Map<UUID, MarketOrder> expected = new HashMap<>();
    for (int index = 0; index < 50; index++) {
      var order = reservations().reserve(buyer, request(fixed, online(TradeTerms.Delivery.MEETUP), 1));
      if (index % 2 == 0) {
        order = orders().accept(seller, order.identity().id());
      }
      expected.put(order.identity().id(), order);
      order = reservations().reserve(buyer, request(negotiated, null, 1));
      if (index % 2 == 0) {
        UUID id = order.identity().id();
        orders().accept(seller, id);
        orders().propose(buyer, id, online(TradeTerms.Delivery.PLATFORM));
        order = orders().confirm(buyer, id, 1);
      }
      expected.put(order.identity().id(), order);
    }
    clock.advance(Duration.ofMinutes(10));
    app.close();
    connect();
    var restored = orders().history(buyer, 100, 0);
    assertEquals(100, restored.size());
    for (var order : restored) {
      var original = expected.remove(order.identity().id());
      assertNotNull(original);
      assertEquals(original.identity(), order.identity());
      assertEquals(original.snapshot(), order.snapshot());
      assertEquals(original.progress(), order.progress());
      assertEquals(original.acceptanceDeadline(), order.acceptanceDeadline());
      assertEquals(original.paymentDeadline(), order.paymentDeadline());
    }
    assertTrue(expected.isEmpty());
  }

  private DeliveryService deliveries() {
    return app.getBean(DeliveryService.class);
  }

  @Test
  void lateOnlineSuccessRefundsWithoutRestoringTheOrderAndRetriesOnlyOnce() {
    Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.MEETUP));
    assertEquals(MarketOrder.Status.AWAITING_PAYMENT, orders().find(buyer, id).status());
    payments().beginOnline(buyer, id).orElseThrow();
    orders().requestCancellation(buyer, id, "Could not collect");
    clock.advance(Duration.ofMinutes(30));
    assertEquals(PaymentRecord.Work.PENDING,
        payments().applySimulatedResult(id, BigDecimal.TEN, true).refund());
    assertEquals(MarketOrder.Status.CANCELLED, orders().find(buyer, id).status());
    assertEquals(1, stock(item).details().availableQuantity());
    failNext.set(PaymentChannel.Operation.REFUND);
    assertEquals(PaymentRecord.Work.FAILED, payments().processPending(id).orElseThrow().refund());
    assertThrows(SecurityException.class, () -> payments().retry(buyer, id));
    assertThrows(SecurityException.class, () -> payments().failedWork(buyer, 100, 0));
    assertTrue(payments().failedWork(admin, 100, 0).stream()
        .anyMatch(payment -> payment.orderId().equals(id)));
    app.close();
    connect();
    for (int retry = 0; retry < 10; retry++) {
      assertEquals(PaymentRecord.Work.SUCCEEDED, payments().retry(admin, id).orElseThrow().refund());
      payments().applySimulatedResult(id, BigDecimal.TEN, true);
    }
    assertEquals(1, effects(id, "CAPTURE"));
    assertEquals(1, effects(id, "REFUND"));
    assertEquals(0, effects(id, "SETTLE"));
    assertEquals(1, stock(item).details().availableQuantity());
  }

  @Test
  void onlineSettlementRequiresReceiptAndFailedSettlementCanBeRetried() {
    Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
    UUID id = reserveAndAccept(item, online(TradeTerms.Delivery.MEETUP));
    payments().beginOnline(buyer, id).orElseThrow();
    assertThrows(IllegalArgumentException.class, () ->
        payments().applySimulatedResult(id, BigDecimal.ONE, true));
    assertEquals(PaymentRecord.Capture.FAILED,
        payments().applySimulatedResult(id, BigDecimal.TEN, false).capture());
    assertEquals(MarketOrder.Status.AWAITING_PAYMENT, orders().find(buyer, id).status());
    payments().applySimulatedResult(id, BigDecimal.TEN, true);
    assertEquals(PaymentRecord.Capture.SUCCEEDED, payments().beginOnline(buyer, id).orElseThrow().capture());
    assertEquals(PaymentRecord.Work.NONE, payments().processPending(id).orElseThrow().settlement());
    assertThrows(IllegalStateException.class, () -> orders().requestCancellation(buyer, id, "Paid"));
    assertThrows(SecurityException.class, () -> orders().confirmReceipt(seller, id));
    orders().confirmReceipt(buyer, id);
    failNext.set(PaymentChannel.Operation.SETTLE);
    assertEquals(PaymentRecord.Work.FAILED, payments().processPending(id).orElseThrow().settlement());
    assertEquals(PaymentRecord.Work.SUCCEEDED, payments().retry(admin, id).orElseThrow().settlement());
    orders().confirmReceipt(buyer, id);
    payments().retry(admin, id);
    assertEquals(1, effects(id, "SETTLE"));
    assertEquals(0, stock(item).activeTradeCount());
  }

  @Test
  void offlineConfirmationWorksInBothOrdersWithoutSimulatedFunds() {
    Product item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
    var meetup = new TradeTerms.Option(Optional.of(TradeTerms.Payment.IN_PERSON),
        TradeTerms.Delivery.MEETUP);
    UUID first = reserveAndAccept(item, meetup);
    UUID second = reserveAndAccept(item, meetup);
    assertThrows(SecurityException.class, () -> payments().confirmOffline(buyer, first));
    assertEquals(MarketOrder.Status.AWAITING_DELIVERY, orders().confirmReceipt(buyer, first).status());
    assertEquals(MarketOrder.Status.COMPLETED, payments().confirmOffline(seller, first).status());
    assertEquals(MarketOrder.Status.AWAITING_DELIVERY, payments().confirmOffline(seller, second).status());
    assertEquals(MarketOrder.Status.COMPLETED, orders().confirmReceipt(buyer, second).status());
    assertTrue(payments().processPending(first).isEmpty());
    assertTrue(payments().processPending(second).isEmpty());
    assertEquals(0, stock(item).activeTradeCount());
  }

  private UUID reserveAndAccept(Product item, TradeTerms.Option option) {
    UUID id = reservations().reserve(buyer, request(item, option, 1)).identity().id();
    orders().accept(seller, id);
    return id;
  }

  private int effects(UUID order, String operation) {
    return sql.queryForObject("""
        SELECT COUNT(*) FROM simulated_fund_effect WHERE order_id = ? AND operation = ?
        """, Integer.class, order.toString(), operation);
  }

  private PaymentService payments() { return app.getBean(PaymentService.class); }

  @Test
  void twentyCompetingBuyersOnlyReserveOneItemAndReplayDoesNotDeductAgain() throws Exception {
    Product item = publish(1, false, TradeTerms.Confirmation.SKIPPED);
    var buyers = new ArrayList<Long>();
    for (int index = 0; index < 20; index++) {
      buyers.add(account());
    }
    var request = request(item, online(TradeTerms.Delivery.MEETUP), 1);
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(20);
    try {
      List<Future<MarketOrder>> results = new ArrayList<>();
      for (long user : buyers) {
        results.add(pool.submit(() -> {
          start.await();
          try {
            return reservations().reserve(user, request);
          } catch (IllegalStateException unavailable) {
            return null;
          }
        }));
      }
      start.countDown();
      var winners = new ArrayList<MarketOrder>();
      for (var result : results) {
        var order = result.get(20, TimeUnit.SECONDS);
        if (order != null) {
          winners.add(order);
        }
      }
      assertEquals(1, winners.size());
      var winner = winners.get(0).identity();
      assertEquals(winner.id(), reservations().reserve(winner.buyerId(), request).identity().id());
      assertEquals(0, stock(item).details().availableQuantity());
      assertEquals(1, stock(item).activeTradeCount());
    } finally {
      pool.shutdownNow();
      assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
    }
  }

  @Test
  void invalidReservationLeavesNoOrderAndPublishedRevisionCannotBeUsedAfterEdit() {
    Product item = publish(2, false, TradeTerms.Confirmation.SKIPPED);
    assertThrows(IllegalArgumentException.class, () ->
        reservations().reserve(buyer, request(item, null, 1)));
    assertThrows(SecurityException.class, () ->
        reservations().reserve(seller, request(item, online(TradeTerms.Delivery.MEETUP), 1)));
    assertThrows(IllegalStateException.class, () -> reservations().reserve(buyer,
        new ReservationService.Request(UUID.randomUUID(), item.id(), item.version(),
            BigDecimal.ONE, 1, online(TradeTerms.Delivery.MEETUP))));
    assertEquals(2, stock(item).details().availableQuantity());
    assertTrue(orders().history(buyer, 20, 0).isEmpty());
    app.getBean(ProductService.class).revise(seller, item.id(), item.version(), item.details());
    assertThrows(IllegalStateException.class, () ->
        reservations().reserve(buyer, request(item, online(TradeTerms.Delivery.MEETUP), 1)));
  }

  @Test
  void negotiationSurvivesRestartAndBothConfirmationsMustUseTheLatestVersion() {
    Product item = publish(3, false, TradeTerms.Confirmation.REQUIRED);
    var order = reservations().reserve(buyer, request(item, null, 2));
    UUID id = order.identity().id();
    assertThrows(SecurityException.class, () -> orders().accept(buyer, id));
    orders().accept(seller, id);
    orders().propose(buyer, id, online(TradeTerms.Delivery.MEETUP));
    orders().confirm(buyer, id, 1);
    orders().propose(seller, id, online(TradeTerms.Delivery.PLATFORM));
    clock.advance(Duration.ofHours(25));
    assertFalse(orders().expire(id));
    app.close();
    connect();
    assertEquals(new BigDecimal("20.00"), orders().find(buyer, id).snapshot().total());
    assertThrows(IllegalStateException.class, () -> orders().confirm(seller, id, 1));
    assertEquals(MarketOrder.Status.NEGOTIATING, orders().confirm(seller, id, 2).status());
    var accepted = orders().confirm(buyer, id, 2);
    assertEquals(clock.instant().plus(Duration.ofMinutes(30)), accepted.paymentDeadline());
    assertEquals(accepted.paymentDeadline(), orders().accept(seller, id).paymentDeadline());
    assertThrows(SecurityException.class, () -> orders().find(admin, id));
  }

  @Test
  void cancellationNeedsAnAnswerAndDeadlineAndReplayNeverReleaseStockTwice() {
    Product item = publish(3, false, TradeTerms.Confirmation.SKIPPED);
    UUID id = reservations().reserve(buyer, request(item, online(TradeTerms.Delivery.MEETUP), 2))
        .identity().id();
    orders().requestCancellation(buyer, id, "Change of plans");
    var request = orders().cancellation(seller, id).orElseThrow();
    assertThrows(SecurityException.class, () ->
        orders().answerCancellation(buyer, id, request.id(), true));
    orders().answerCancellation(seller, id, request.id(), false);
    assertEquals(1, stock(item).details().availableQuantity());
    orders().requestCancellation(seller, id, "Unavailable");
    var second = orders().cancellation(buyer, id).orElseThrow();
    for (int retry = 0; retry < 10; retry++) {
      assertEquals(MarketOrder.Status.CANCELLED,
          orders().answerCancellation(buyer, id, second.id(), true).status());
    }
    assertEquals(3, stock(item).details().availableQuantity());
    UUID expiring = reservations().reserve(buyer,
        request(item, online(TradeTerms.Delivery.MEETUP), 1)).identity().id();
    clock.advance(Duration.ofHours(24));
    assertEquals(MarketOrder.Status.CANCELLED, orders().accept(seller, expiring).status());
    assertFalse(orders().expire(expiring));
    assertEquals(3, stock(item).details().availableQuantity());
  }

  private long account() {
    String email = UUID.randomUUID() + "@example.edu";
    sql.update("INSERT INTO market_user (email, email_verified_at) VALUES (?, CURRENT_TIMESTAMP)",
        email);
    long id = sql.queryForObject("SELECT id FROM market_user WHERE email = ?", Long.class, email);
    users.add(id);
    return id;
  }

  private Product publish(int quantity, boolean gift, TradeTerms.Confirmation confirmation) {
    var payments = gift || confirmation == TradeTerms.Confirmation.REQUIRED
        ? Set.<TradeTerms.Payment>of() : Set.of(TradeTerms.Payment.ONLINE, TradeTerms.Payment.IN_PERSON);
    var deliveries = confirmation == TradeTerms.Confirmation.REQUIRED
        ? Set.<TradeTerms.Delivery>of() : Set.of(TradeTerms.Delivery.MEETUP, TradeTerms.Delivery.PLATFORM);
    var terms = new TradeTerms(gift ? TradeTerms.Type.GIFT : TradeTerms.Type.SALE,
        gift ? BigDecimal.ZERO : BigDecimal.TEN, gift ? null : TradeTerms.AfterSale.SUPPORTED,
        confirmation, payments, deliveries);
    var details = new ProductDetails("Book", "New copy", "Books", ProductDetails.Condition.NEW_UNUSED,
        null, List.of(), quantity, terms);
    var service = app.getBean(ProductService.class);
    var draft = service.createDraft(seller, details);
    products.add(draft.id());
    var pending = service.submitForReview(seller, draft.id(), draft.version());
    return service.review(admin, pending.id(), pending.version(), ReviewDecision.approval());
  }

  private ReservationService.Request request(Product item, TradeTerms.Option selection, int count) {
    return new ReservationService.Request(UUID.randomUUID(), item.id(), item.version(),
        item.details().terms().unitPrice(), count, selection);
  }

  private static TradeTerms.Option online(TradeTerms.Delivery delivery) {
    return new TradeTerms.Option(Optional.of(TradeTerms.Payment.ONLINE), delivery);
  }

  private Product stock(Product item) {
    return app.getBean(ProductStore.class).find(item.id()).orElseThrow();
  }

  private ReservationService reservations() { return app.getBean(ReservationService.class); }
  private OrderService orders() { return app.getBean(OrderService.class); }

  private static final class TestClock extends Clock {
    private final AtomicReference<Instant> time =
        new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));

    void advance(Duration duration) { time.updateAndGet(now -> now.plus(duration)); }
    @Override public Instant instant() { return time.get(); }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
  }
}
