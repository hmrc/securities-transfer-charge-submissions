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

package uk.gov.hmrc.securitiestransferchargesubmissions.utils

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.{Clock, Instant, ZoneId, ZoneOffset}

class DateTimeUtilsSpec extends AnyWordSpec with Matchers:

  private def utcDateTimeAt(instant: String, zone: ZoneId = ZoneOffset.UTC): String =
    DateTimeUtils.utcDateTimeNow(Clock.fixed(Instant.parse(instant), zone))

  "DateTimeUtils.utcDateTimeNow" should:
    "return the clock's current time as a UTC date-time" in:
      utcDateTimeAt("2026-03-31T12:00:00Z") shouldBe "2026-03-31T12:00:00Z"

    "use UTC, not the clock's zone, when that zone is already on the next day" in:
      utcDateTimeAt("2026-03-31T23:30:15Z", ZoneId.of("Europe/London")) shouldBe "2026-03-31T23:30:15Z"

    "drop fractions of a second to match ETMP's yyyy-MM-ddTHH:mm:ssZ format" in:
      utcDateTimeAt("2026-03-31T23:59:59.999999Z") shouldBe "2026-03-31T23:59:59Z"

    "pad single-digit fields" in:
      utcDateTimeAt("2026-01-02T03:04:05Z") shouldBe "2026-01-02T03:04:05Z"
