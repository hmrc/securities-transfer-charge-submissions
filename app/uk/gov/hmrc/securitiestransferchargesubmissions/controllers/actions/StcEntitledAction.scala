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

package uk.gov.hmrc.securitiestransferchargesubmissions.controllers.actions

import play.api.Logging
import play.api.libs.json.{JsArray, Json}
import play.api.mvc.*
import uk.gov.hmrc.auth.core.retrieve.v2.Retrievals
import uk.gov.hmrc.auth.core.{AuthConnector, AuthorisedFunctions, Enrolments}
import uk.gov.hmrc.http.HeaderCarrier
import uk.gov.hmrc.play.http.HeaderCarrierConverter
import uk.gov.hmrc.securitiestransferchargesubmissions.config.AppConfig
import uk.gov.hmrc.securitiestransferchargesubmissions.models.api.ApiErrorResponse
import uk.gov.hmrc.securitiestransferchargesubmissions.services.ErrorMessages

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

/** A request whose caller has a valid session and is entitled to `subscriptionId`. */
final case class StcEntitledRequest[A](
  request: Request[A],
  correlationId: String,
  subscriptionId: String
) extends WrappedRequest[A](request)

/** Authenticates the caller, reads the `correlation-id` and `subscription-id` headers, and checks that the caller
  * holds an activated STC enrolment whose STC ID matches `subscription-id`. This happens before the controller runs,
  * so nothing downstream (including ETMP) is reached by a caller who isn't entitled.
  *
  * Outcomes, in order:
  *  - no valid session: the auth exception propagates and the app's error handler returns 401
  *  - a required header is missing or blank: 400
  *  - no activated STC enrolment, or its STC ID differs from `subscription-id`: 403
  */
@Singleton
class StcEntitledAction @Inject()(
  override val authConnector: AuthConnector,
  appConfig: AppConfig,
  val parser: BodyParsers.Default
)(implicit val executionContext: ExecutionContext)
    extends ActionBuilder[StcEntitledRequest, AnyContent]
    with AuthorisedFunctions
    with Logging:

  override def invokeBlock[A](
    request: Request[A],
    block: StcEntitledRequest[A] => Future[Result]
  ): Future[Result] =
    given hc: HeaderCarrier = HeaderCarrierConverter.fromRequest(request)

    authorised().retrieve(Retrievals.allEnrolments) { enrolments =>
      requiredHeaders(request).flatMap(checkEntitled(enrolments)) match
        case Left(result)                           => Future.successful(result)
        case Right((correlationId, subscriptionId)) =>
          block(StcEntitledRequest(request, correlationId, subscriptionId))
    }

  private def requiredHeaders(request: RequestHeader): Either[Result, (String, String)] =
    (headerValue(request, "correlation-id"), headerValue(request, "subscription-id")) match
      case (Some(correlationId), Some(subscriptionId)) => Right((correlationId, subscriptionId))
      case _ =>
        Left(
          Results.BadRequest(
            ApiErrorResponse.asJson(
              error = ErrorMessages.InvalidTransferData,
              details = Some(JsArray(Seq(Json.obj("message" -> ErrorMessages.MissingRequiredHeaders))))
            )
          )
        )

  private def checkEntitled(enrolments: Enrolments)(headers: (String, String)): Either[Result, (String, String)] =
    val (correlationId, subscriptionId) = headers
    // A caller can hold several STC enrolments (one per STC ID), so look at all of them, not just the first.
    val entitled = enrolments.enrolments.exists { enrolment =>
      enrolment.key == appConfig.stcEnrolmentKey &&
        enrolment.isActivated &&
        enrolment.getIdentifier(appConfig.stcEnrolmentIdentifier).exists(_.value == subscriptionId)
    }
    if entitled then Right(headers)
    else
      logger.warn(s"Caller is not entitled to the requested STC ID (correlation-id: $correlationId)")
      Left(Results.Forbidden(ApiErrorResponse.asJson(ErrorMessages.NotEntitledToStcId)))

  private def headerValue(request: RequestHeader, name: String): Option[String] =
    request.headers.get(name).map(_.trim).filter(_.nonEmpty)
