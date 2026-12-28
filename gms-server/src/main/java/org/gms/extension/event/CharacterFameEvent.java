package org.gms.extension.event;

import org.gms.client.Character;
import org.gms.extension.api.HostEvent;

/** A player's request to raise or lower another character's fame succeeded. */
public record CharacterFameEvent(Character giver, Character target, int delta) implements HostEvent {
}
