package com.tracel.platform.common.rollback.paste;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shared kill switch of one paste.
 */
public final class Fuse {
    private static final Logger LOG = Logger.getLogger(Fuse.class.getName());

    public boolean dead;

    void trip(Throwable failure) {
        if (dead) return;
        dead = true;
        LOG.log(Level.WARNING, "Section paste failed mid-write; the rest of this group is written block by block.", failure);
    }
}
