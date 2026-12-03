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

package uk.gov.hmrc.securitiestransferchargesubmissions.controllers

import play.api.Logging
import play.api.libs.json.*
import play.api.mvc.*
import uk.gov.hmrc.play.bootstrap.backend.controller.BackendController
import uk.gov.hmrc.securitiestransferchargesubmissions.controllers.actions.{StcEntitledAction, StcEntitledRequest}
import uk.gov.hmrc.securitiestransferchargesubmissions.connectors.{SubmissionConnector, ViewTransactionResult}
import uk.gov.hmrc.securitiestransferchargesubmissions.models.SubmissionBatchPayload
import uk.gov.hmrc.securitiestransferchargesubmissions.models.api.ApiErrorResponse
import uk.gov.hmrc.securitiestransferchargesubmissions.services.ErrorMessages

import javax.inject.{Inject, Singleton}
import scala.concurrent.{ExecutionContext, Future}

@Singleton
class SubmissionController @Inject()(
  cc: ControllerComponents,
  submissionConnector: SubmissionConnector,
  stcEntitledAction: StcEntitledAction
)(using ec: ExecutionContext) extends BackendController(cc) with Logging:

  def submitBatchAction(submissionId: String): Action[AnyContent] = stcEntitledAction.async { implicit request =>
    validateRequest(request) match
      case Left(result) => Future.successful(result)
      case Right(payload) =>
        submissionConnector
          .submitTransfers(
            subscriptionId = request.subscriptionId,
            submissionId = submissionId,
            correlationId = request.correlationId,
            declaration = payload.declaration,
            transfers = payload.transfers
          )
          .map(charges => Created(Json.obj("success" -> Json.obj("charges" -> charges))))
          .recover(handleClientMappingErrors)
  }   
      
    
  def viewTransactionAction(utrn: String): Action[AnyContent] = stcEntitledAction.async { implicit request =>
    validateViewInputs(utrn)(request) match
      case Left(result) => Future.successful(result)
      case Right(_) =>
        submissionConnector
          .viewTransaction(subscriptionId = request.subscriptionId, utrn = utrn, correlationId = request.correlationId)
          .map {
            case ViewTransactionResult.Found(transaction) => Ok(Json.toJson(transaction))
            case ViewTransactionResult.StcIdNotFound      => notFound(ErrorMessages.StcIdNotFoundCode, ErrorMessages.StcIdNotFound)
            case ViewTransactionResult.UtrnNotFound       => notFound(ErrorMessages.UtrnNotFoundCode, ErrorMessages.UtrnNotFound)
          }
          .recover { case e =>
            logger.error(s"Failed to view transaction [correlationId=${request.correlationId}]", e)
            InternalServerError(ApiErrorResponse.asJson(ErrorMessages.ViewTransactionFailed))
          }
  }

  // Limits from the ETMP STC Transaction View OAS; checked here so caller mistakes are 400s, not ETMP failures.
  private val CorrelationIdPattern = "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$".r
  private val MaxStcIdLength = 15
  private val MaxUtrnLength = 12

  private def validateViewInputs(utrn: String)(request: StcEntitledRequest[?]): Either[Result, Unit] =
    val errors = Seq(
      Option.when(!CorrelationIdPattern.matches(request.correlationId))(ErrorMessages.InvalidCorrelationId),
      Option.when(request.subscriptionId.length > MaxStcIdLength)(ErrorMessages.InvalidStcId),
      Option.when(utrn.isBlank || utrn.length > MaxUtrnLength)(ErrorMessages.InvalidUtrn)
    ).flatten
    if errors.isEmpty then Right(())
    else Left(badRequest(ErrorMessages.InvalidRequest, Some(JsArray(errors.map(m => Json.obj("message" -> m))))))

  private def validateRequest(request: Request[AnyContent]): Either[Result, SubmissionBatchPayload] =
    // Headers and entitlement have already been checked by StcEntitledAction.

    // Phase 2 – fail fast: body must be valid JSON that matches the expected schema.
    val payload: SubmissionBatchPayload = request.body.asJson match
      case None =>
        return Left(singleDetailBadRequest(Json.obj("message" -> ErrorMessages.MalformedJsonBody)))
      case Some(body) =>
        body.validate[SubmissionBatchPayload].asEither match
          case Left(jsErrors) =>
            return Left(singleDetailBadRequest(JsError.toJson(jsErrors)))
          case Right(p) => p

    // Phase 3 – payload constraints: checks are currently mutually exclusive.
    if payload.transfers.isEmpty then
      Left(singleDetailBadRequest(Json.obj("message" -> ErrorMessages.EmptyTransferBatch)))
    else if !hasUniqueRecordIds(payload) then
      Left(singleDetailBadRequest(Json.obj("message" -> ErrorMessages.DuplicateRecordIds)))
    else
      Right(payload)

  private def singleDetailBadRequest(detail: JsValue): Result =
    badRequest(ErrorMessages.InvalidTransferData, Some(JsArray(Seq(detail))))

  private def hasUniqueRecordIds(payload: SubmissionBatchPayload): Boolean =
    val recordIds = payload.transfers.map(_.recordId)
    recordIds.distinct.size == recordIds.size


  // `code` is the stable value for callers to match on; `error` is human-readable and may change.
  private def notFound(code: String, error: String): Result =
    NotFound(ApiErrorResponse.asJson(error) ++ Json.obj("code" -> code))

  private def badRequest(error: String, details: Option[JsValue] = None): Result =
    BadRequest(ApiErrorResponse.asJson(error = error, details = details))

  private def handleClientMappingErrors: PartialFunction[Throwable, Result] =
    case e: JsResultException =>
      badRequest(ErrorMessages.InvalidTransferData, Some(JsError.toJson(e.errors)))
    case _: IllegalArgumentException =>
      badRequest(ErrorMessages.InvalidTransferData)
