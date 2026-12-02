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

import uk.gov.hmrc.auth.core.authorise.Predicate
import uk.gov.hmrc.auth.core.retrieve.Retrieval
import uk.gov.hmrc.auth.core.{AuthConnector, Enrolment, EnrolmentIdentifier, Enrolments, MissingBearerToken}
import uk.gov.hmrc.http.HeaderCarrier

import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.{ExecutionContext, Future}

/** Stub of the auth service. Every call returns the current `StubAuthConnector.behaviour`; by default the caller
  * holds an activated STC enrolment for `sub-id-001`, the STC ID used throughout the tests. Only one STC
  * enrolment is supported because `Enrolments.getEnrolment` returns the first match by key.
  */
class StubAuthConnector extends AuthConnector {
  override def authorise[A](predicate: Predicate, retrieval: Retrieval[A])(implicit hc: HeaderCarrier, ec: ExecutionContext): Future[A] =
    StubAuthConnector.behaviour.get() match
      case StubAuthConnector.NoSession          => Future.failed(new MissingBearerToken)
      case StubAuthConnector.Enrolled(enrolments) => Future.successful(enrolments.asInstanceOf[A])
}

object StubAuthConnector:
  sealed trait Behaviour
  case object NoSession extends Behaviour
  final case class Enrolled(enrolments: Enrolments) extends Behaviour

  def stcEnrolments(stcIds: Seq[String], state: String = "Activated"): Enrolments =
    Enrolments(stcIds.map(id => Enrolment("HMRC-STC-ORG", Seq(EnrolmentIdentifier("STCID", id)), state)).toSet)

  private val defaultBehaviour: Behaviour = Enrolled(stcEnrolments(Seq("sub-id-001")))

  val behaviour = new AtomicReference[Behaviour](defaultBehaviour)

  def reset(): Unit = behaviour.set(defaultBehaviour)
