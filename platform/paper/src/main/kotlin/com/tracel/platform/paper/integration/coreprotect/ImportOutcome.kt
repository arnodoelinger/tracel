package com.tracel.platform.paper.integration.coreprotect

import com.tracel.platform.paper.integration.coreprotect.tally.ImportTally

/**
 * How an import ended.
 */
class ImportOutcome(val outlook: ImportOutlook, val tally: ImportTally, val stopped: Boolean, val tookMillis: Long)
