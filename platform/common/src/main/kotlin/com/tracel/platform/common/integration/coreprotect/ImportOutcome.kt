package com.tracel.platform.common.integration.coreprotect

import com.tracel.platform.common.integration.coreprotect.tally.ImportTally

/**
 * How an import ended.
 */
public class ImportOutcome(public val outlook: ImportOutlook, public val tally: ImportTally, public val stopped: Boolean, public val tookMillis: Long)
