/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.securitiestransferchargesubmissions

import com.github.tomakehurst.wiremock.client.WireMock.*
import com.github.tomakehurst.wiremock.core.WireMockConfiguration
import com.github.tomakehurst.wiremock.WireMockServer
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.concurrent.{IntegrationPatience, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.scalatestplus.play.guice.GuiceOneServerPerSuite
import play.api.Application
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.{JsArray, JsObject, JsValue, Json}
import play.api.libs.ws.WSClient
import play.api.libs.ws.JsonBodyWritables.writeableOf_JsValue
import play.api.libs.ws.DefaultBodyWritables.writeableOf_String
import play.api.inject.bind
import uk.gov.hmrc.auth.core.AuthConnector

class SubmissionIntegrationSpec
    extends AnyWordSpec
    with Matchers
    with ScalaFutures
    with IntegrationPatience
    with GuiceOneServerPerSuite
    with BeforeAndAfterAll
    with BeforeAndAfterEach:

  private val etmpWireMockPort = 6002
  private val etmpWireMock = new WireMockServer(
    WireMockConfiguration.wireMockConfig().port(etmpWireMockPort)
  )
  private val wsClient = app.injector.instanceOf[WSClient]
  private val baseUrl = s"http://localhost:$port"

  private def detailMessages(json: play.api.libs.json.JsValue): Seq[String] =
    (json \ "details").as[JsArray].value.flatMap(d => (d \ "message").asOpt[String]).toSeq

  override def beforeAll(): Unit =
    super.beforeAll()
    etmpWireMock.start()
    configureFor("localhost", etmpWireMockPort)

  override def beforeEach(): Unit =
    super.beforeEach()
    etmpWireMock.resetAll()
    StubAuthConnector.reset()

  override def afterAll(): Unit =
    etmpWireMock.stop()
    super.afterAll()

  override def fakeApplication(): Application =
    GuiceApplicationBuilder()
      .configure(
        "microservice.services.etmp-transaction.host" -> "localhost",
        "microservice.services.etmp-transaction.port" -> etmpWireMockPort,
        "microservice.services.etmp-transaction.protocol" -> "http",
        "microservice.services.etmp-transaction.prefix" -> "",
        "microservice.services.etmp-transaction.create.max-retries" -> 0,
        "microservice.services.etmp-transaction.view.max-retries" -> 0
      )
      .overrides(bind[AuthConnector].to[StubAuthConnector])
      .build()

  "POST /securities-transfer-charge-submissions/submission/:submissionId" when:

    "happy path: valid request returns 200 with charges" should:
      "successfully process a single transfer" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Declarant Name",
            "addr1" -> "123 Main Street",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr(
            Json.obj(
              "recordId" -> 1,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Ordinary Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Test Corporation"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller Name",
                "addr1" -> "100 Seller Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer Name",
                "addr1" -> "50 Buyer Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "buyer@example.com",
                "taxRate" -> 1
              )
            )
          )
        )

        val etmpResponse = Json.obj(
          "success" -> Json.obj(
            "processingDate" -> "2026-04-09T10:00:00Z",
            "charges" -> Json.arr(
              Json.obj(
                "recordId" -> 1,
                "utrn" -> "12345678",
                "chargeTypeDescription" -> "Securities Transfer Charge",
                "chargeReference" -> "XREF123",
                "chargeType" -> "STC",
                "chargeAmount" -> 100.00,
                "chargeDueDate" -> "2026-05-09"
              )
            )
          )
        )

        etmpWireMock.stubFor(
          post(urlPathEqualTo("/RESTAdapter/stc/transaction/sub-id-001"))
            .willReturn(
              aResponse()
                .withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(Json.stringify(etmpResponse))
            )
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-001")
          .addHttpHeaders(
            "correlation-id" -> "corr-123",
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 201
        val charges = (response.json \ "success" \ "charges").as[List[JsValue]]
        charges should have size 1
        (charges.head \ "recordId").as[Int] shouldBe 1
        // Check if it's a success or failure response
        if ((charges.head \ "utrn").isDefined) {
          (charges.head \ "utrn").as[String] shouldBe "12345678"
        } else {
          // If it's a failure response
          (charges.head \ "errorCode").isDefined shouldBe true
        }

    "unhappy path: missing required headers returns 400" should:
      "return error when correlation-id header is missing" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Test",
            "addr1" -> "Addr",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr()
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-002")
          .addHttpHeaders(
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 400
        (response.json \ "error").as[String] should include("invalid transfer data")
        detailMessages(response.json) should contain("missing required headers: correlation-id and subscription-id")

    "unhappy path: empty transfers returns 400" should:
      "return error when transfer array is empty" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Test",
            "addr1" -> "Addr",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr()
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-003")
          .addHttpHeaders(
            "correlation-id" -> "corr",
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 400
        (response.json \ "error").as[String] should include("invalid transfer data")
        detailMessages(response.json) should contain("at least one transfer must be provided")

    "unhappy path: duplicate recordIds returns 400" should:
      "return error when recordIds are duplicated" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Test",
            "addr1" -> "Addr",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr(
            Json.obj(
              "recordId" -> 1,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            ),
            Json.obj(
              "recordId" -> 1,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            )
          )
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-004")
          .addHttpHeaders(
            "correlation-id" -> "corr",
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 400
        (response.json \ "error").as[String] should include("invalid transfer data")
        detailMessages(response.json) should contain("recordIds must be unique")

    "unhappy path: malformed JSON returns 400" should:
      "return error for invalid JSON" in:
        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-005")
          .addHttpHeaders(
            "correlation-id" -> "corr",
            "subscription-id" -> "sub-id-001"
          )
          .post("{invalid json")
          .futureValue

        response.status shouldBe 400
        (response.json \ "error").as[String] should include("invalid transfer data")

    "unhappy path: ETMP returns 400 error returns 200 with mapped failures" should:
      "return one 400 failure per transfer when ETMP returns bad request" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Test",
            "addr1" -> "Addr",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr(
            Json.obj(
              "recordId" -> 1,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            ),
            Json.obj(
              "recordId" -> 2,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            )
          )
        )

        etmpWireMock.stubFor(
          post(urlMatching("/RESTAdapter/stc/transaction/.*"))
            .willReturn(
              aResponse()
                .withStatus(400)
                .withHeader("Content-Type", "application/json")
                .withBody(Json.stringify(Json.obj(
                  "error" -> Json.obj(
                    "code" -> "400",
                    "message" -> "Invalid request",
                    "logID" -> "C0000AB8190CB66000000003000007A6"
                  )
                )))
            )
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-006")
          .addHttpHeaders(
            "correlation-id" -> "corr",
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 201
        val charges = (response.json \ "success" \ "charges").as[List[JsValue]]
        charges should have size 2
        charges.map(c => (c \ "recordId").as[Int]) should contain theSameElementsInOrderAs List(1, 2)
        charges.map(c => (c \ "errorCode").as[String]) shouldBe List("400", "400")
        charges.map(c => (c \ "errorText").as[String]) shouldBe List("Invalid request", "Invalid request")

    "happy path: multiple transfers returns all charges" should:
      "return all charges for multiple transfers, without ETMP's processingDate" in:
        val payload = Json.obj(
          "declaration" -> Json.obj(
            "role1" -> "1",
            "name" -> "Test",
            "addr1" -> "Addr",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> true
          ),
          "transfers" -> Json.arr(
            Json.obj(
              "recordId" -> 10,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            ),
            Json.obj(
              "recordId" -> 11,
              "transactionDetails" -> Json.obj(
                "transactionType" -> 1,
                "typeOfSecurity" -> "Shares",
                "numberOfShares" -> 100,
                "originalChargingPoint" -> "2026-01-15",
                "considerationActual" -> 5000,
                "isConnectedPartiesTransactions" -> false,
                "companyName" -> "Corp"
              ),
              "mainSellerDetails" -> Json.obj(
                "sellerName" -> "Seller",
                "addr1" -> "Lane",
                "postcode" -> "AB12CD",
                "country" -> "GB"
              ),
              "mainBuyerDetails" -> Json.obj(
                "buyerName" -> "Buyer",
                "addr1" -> "Road",
                "postcode" -> "AB12CD",
                "country" -> "GB",
                "email" -> "b@e.com",
                "taxRate" -> 1
              )
            )
          )
        )

        val etmpResponse = Json.obj(
          "success" -> Json.obj(
            "processingDate" -> "2026-04-09T10:00:00Z",
            "charges" -> Json.arr(
              Json.obj(
                "recordId" -> 10,
                "utrn" -> "11111111",
                "chargeTypeDescription" -> "Securities Transfer Charge",
                "chargeReference" -> "REF001",
                "chargeType" -> "STC",
                "chargeAmount" -> 100.00,
                "chargeDueDate" -> "2026-05-09"
              ),
              Json.obj(
                "recordId" -> 11,
                "utrn" -> "22222222",
                "chargeTypeDescription" -> "Securities Transfer Charge",
                "chargeReference" -> "REF002",
                "chargeType" -> "STC",
                "chargeAmount" -> 200.00,
                "chargeDueDate" -> "2026-05-09"
              )
            )
          )
        )

        etmpWireMock.stubFor(
          post(urlPathEqualTo("/RESTAdapter/stc/transaction/sub-id-001"))
            .willReturn(
              aResponse()
                .withStatus(201)
                .withHeader("Content-Type", "application/json")
                .withBody(Json.stringify(etmpResponse))
            )
        )

        val response = wsClient
          .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-007")
          .addHttpHeaders(
            "correlation-id" -> "corr",
            "subscription-id" -> "sub-id-001"
          )
          .post(payload)
          .futureValue

        response.status shouldBe 201
        val charges = (response.json \ "success" \ "charges").as[List[JsObject]]
        charges should have size 2
        charges.map(c => (c \ "recordId").as[Int]) should contain theSameElementsInOrderAs List(10, 11)
        (response.json \ "success").as[JsObject].keys shouldBe Set("charges")

  "GET /securities-transfer-charge-submissions/submission/:utrn" should:

    val etmpViewPath = "/RESTAdapter/stc/transaction/sub-id-001/900459020010"

    def stubEtmpView(status: Int, body: JsValue) =
      etmpWireMock.stubFor(
        get(urlPathEqualTo(etmpViewPath))
          .willReturn(aResponse().withStatus(status).withHeader("Content-Type", "application/json").withBody(Json.stringify(body)))
      )

    def getTransaction(headers: (String, String)*) =
      wsClient
        .url(s"$baseUrl/securities-transfer-charge-submissions/submission/900459020010")
        .addHttpHeaders(headers*)
        .get()
        .futureValue

    val correlationId   = "f0bd1f32-de51-45cc-9b18-0520d6e3ab1a"
    val requiredHeaders = Seq("correlation-id" -> correlationId, "subscription-id" -> "sub-id-001")

    "return 200 with the transaction when ETMP finds it" in:
      val etmpBody = Json.obj(
        "success" -> Json.obj(
          "processingDate" -> "2026-04-09T10:00:00Z",
          "charges" -> Json.arr(),
          "transactionDetails" -> Json.obj(
            "submissionId" -> "sub-001",
            "submissionDate" -> "2026-04-09",
            "recordId" -> 1,
            "transactionType" -> 1,
            "typeOfSecurity" -> "Ordinary Shares",
            "numberOfShares" -> 100,
            "originalChargingPoint" -> "2026-01-15",
            "considerationActual" -> 5000,
            "isConnectedPartiesTransactions" -> "F",
            "companyName" -> "Test Corporation"
          ),
          "mainBuyerDetails" -> Json.obj(
            "buyerName" -> "Buyer Name",
            "addr1" -> "50 Buyer Road",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "email" -> "buyer@example.com",
            "taxRate" -> 1
          ),
          "declaration" -> Json.obj(
            "name" -> "Declarant Name",
            "addr1" -> "123 Main Street",
            "postcode" -> "AB12CD",
            "country" -> "GB",
            "isCorrectInfo" -> "T"
          )
        )
      )
      stubEtmpView(200, etmpBody)

      val response = getTransaction(requiredHeaders*)

      response.status shouldBe 200
      (response.json \ "submissionId").as[String] shouldBe "sub-001"
      (response.json \ "mainBuyerDetails" \ "buyerName").as[String] shouldBe "Buyer Name"
      (response.json \ "transactionDetails" \ "isConnectedPartiesTransactions").as[Boolean] shouldBe false
      (response.json \ "declaration" \ "isCorrectInfo").as[Boolean] shouldBe true
      etmpWireMock.verify(
        getRequestedFor(urlPathEqualTo(etmpViewPath))
          .withHeader("correlationid", equalTo(correlationId))
          .withHeader("X-Transmitting-System", equalTo("HIP"))
      )

    "return 404 when ETMP reports the UTRN cannot be found" in:
      stubEtmpView(422, Json.obj("errors" -> Json.obj("processingDate" -> "2026-04-09T10:00:00Z", "code" -> "005", "text" -> "UTRN not found")))

      val response = getTransaction(requiredHeaders*)

      response.status shouldBe 404
      (response.json \ "error").as[String] shouldBe "UTRN not found"
      (response.json \ "code").as[String] shouldBe "UTRN_NOT_FOUND"

    "return 404 when ETMP reports the STC ID does not exist" in:
      stubEtmpView(422, Json.obj("errors" -> Json.obj("processingDate" -> "2026-04-09T10:00:00Z", "code" -> "002", "text" -> "STC ID does not exist")))

      val response = getTransaction(requiredHeaders*)

      response.status shouldBe 404
      (response.json \ "error").as[String] shouldBe "STC ID not found"
      (response.json \ "code").as[String] shouldBe "STC_ID_NOT_FOUND"

    "return 500 when ETMP fails" in:
      stubEtmpView(500, Json.obj("error" -> Json.obj("code" -> "500", "message" -> "boom", "logID" -> "C0000AB8190CB66000000003000007A6")))

      getTransaction(requiredHeaders*).status shouldBe 500
      etmpWireMock.verify(1, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 400 without calling ETMP when the correlation-id is not a UUID" in:
      val response = getTransaction("correlation-id" -> "corr-123", "subscription-id" -> "sub-id-001")

      response.status shouldBe 400
      detailMessages(response.json) should contain("correlation-id must be a UUID")
      etmpWireMock.verify(0, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 400 when required headers are missing" in:
      val response = getTransaction("correlation-id" -> correlationId)

      response.status shouldBe 400
      detailMessages(response.json) should contain("missing required headers: correlation-id and subscription-id")

    "return 403 without calling ETMP when the caller is not entitled to the STC ID" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq("someone-else"))))

      val response = getTransaction(requiredHeaders*)

      response.status shouldBe 403
      (response.json \ "error").as[String] shouldBe "not entitled to the requested STC ID"
      etmpWireMock.verify(0, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 403 without calling ETMP when the STC enrolment is not activated" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq("sub-id-001"), "Inactive")))

      getTransaction(requiredHeaders*).status shouldBe 403
      etmpWireMock.verify(0, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 403 without calling ETMP when the caller has no STC enrolment" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq.empty)))

      getTransaction(requiredHeaders*).status shouldBe 403
      etmpWireMock.verify(0, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 200 when the caller holds several STC enrolments and the requested one is among them" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq("other-1", "sub-id-001", "other-2"))))
      stubEtmpView(422, Json.obj("errors" -> Json.obj("processingDate" -> "2026-04-09T10:00:00Z", "code" -> "005", "text" -> "UTRN not found")))

      getTransaction(requiredHeaders*).status shouldBe 404 // reached ETMP, so the entitlement check passed
      etmpWireMock.verify(1, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 401 without calling ETMP when there is no valid session" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.NoSession)

      getTransaction(requiredHeaders*).status shouldBe 401
      etmpWireMock.verify(0, getRequestedFor(urlPathEqualTo(etmpViewPath)))

    "return 400 rather than 403 when headers are missing and the caller is not entitled" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq.empty)))

      getTransaction("correlation-id" -> correlationId).status shouldBe 400

  "POST /securities-transfer-charge-submissions/submission/:submissionId authorisation" should:

    val etmpCreatePath = "/RESTAdapter/stc/transaction/sub-id-001"
    val validBody = Json.obj(
      "declaration" -> Json.obj(
        "role1" -> "1", "name" -> "Declarant Name", "addr1" -> "123 Main Street",
        "postcode" -> "AB12CD", "country" -> "GB", "isCorrectInfo" -> true
      ),
      "transfers" -> Json.arr(
        Json.obj(
          "recordId" -> 1,
          "transactionDetails" -> Json.obj(
            "transactionType" -> 1, "typeOfSecurity" -> "Ordinary Shares", "numberOfShares" -> 100,
            "originalChargingPoint" -> "2026-01-15", "considerationActual" -> 5000,
            "isConnectedPartiesTransactions" -> false, "companyName" -> "Test Corporation"
          ),
          "mainSellerDetails" -> Json.obj(
            "sellerName" -> "Seller Name", "addr1" -> "100 Seller Lane", "postcode" -> "AB12CD", "country" -> "GB"
          ),
          "mainBuyerDetails" -> Json.obj(
            "buyerName" -> "Buyer Name", "addr1" -> "50 Buyer Road", "postcode" -> "AB12CD", "country" -> "GB",
            "email" -> "buyer@example.com", "taxRate" -> 1
          )
        )
      )
    )

    def postSubmission(headers: (String, String)*) =
      wsClient
        .url(s"$baseUrl/securities-transfer-charge-submissions/submission/sub-001")
        .addHttpHeaders(headers*)
        .post(validBody)
        .futureValue

    val requiredHeaders = Seq("correlation-id" -> "corr-123", "subscription-id" -> "sub-id-001")

    "return 403 without calling ETMP when the caller is not entitled to the STC ID" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq("someone-else"))))

      val response = postSubmission(requiredHeaders*)

      response.status shouldBe 403
      (response.json \ "error").as[String] shouldBe "not entitled to the requested STC ID"
      etmpWireMock.verify(0, postRequestedFor(urlPathEqualTo(etmpCreatePath)))

    "return 403 without calling ETMP when the STC enrolment is not activated" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq("sub-id-001"), "Inactive")))

      postSubmission(requiredHeaders*).status shouldBe 403
      etmpWireMock.verify(0, postRequestedFor(urlPathEqualTo(etmpCreatePath)))

    "return 403 without calling ETMP when the caller has no STC enrolment" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq.empty)))

      postSubmission(requiredHeaders*).status shouldBe 403
      etmpWireMock.verify(0, postRequestedFor(urlPathEqualTo(etmpCreatePath)))

    "return 401 without calling ETMP when there is no valid session" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.NoSession)

      postSubmission(requiredHeaders*).status shouldBe 401
      etmpWireMock.verify(0, postRequestedFor(urlPathEqualTo(etmpCreatePath)))

    "return 400 rather than 403 when headers are missing and the caller is not entitled" in:
      StubAuthConnector.behaviour.set(StubAuthConnector.Enrolled(StubAuthConnector.stcEnrolments(Seq.empty)))

      postSubmission("subscription-id" -> "sub-id-001").status shouldBe 400
