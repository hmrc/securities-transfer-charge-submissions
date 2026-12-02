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

package uk.gov.hmrc.securitiestransferchargesubmissions.services

object ErrorMessages:
  val InvalidTransferData = "invalid transfer data"
  val MalformedJsonBody = "request body must be valid JSON"
  val EmptyTransferBatch = "at least one transfer must be provided"
  val DuplicateRecordIds = "recordIds must be unique"
  val MissingRequiredHeaders = "missing required headers: correlation-id and subscription-id"
  val InvalidRequestCode = "INVALID_REQUEST"
  val StcIdNotFound = "STC ID not found"
  val NotEntitledToStcId = "not entitled to the requested STC ID"
  val UtrnNotFound = "UTRN not found"
  val StcIdNotFoundCode = "STC_ID_NOT_FOUND"
  val UtrnNotFoundCode = "UTRN_NOT_FOUND"
  val ViewTransactionFailed = "failed to retrieve transaction"
  val InvalidRequest = "invalid request"
  val InvalidCorrelationId = "correlation-id must be a UUID"
  val InvalidStcId = "subscription-id must be at most 15 characters"
  val InvalidUtrn = "utrn must be 1 to 12 characters"
