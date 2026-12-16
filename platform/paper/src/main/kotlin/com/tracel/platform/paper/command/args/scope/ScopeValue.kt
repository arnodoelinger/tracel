package com.tracel.platform.paper.command.args.scope

internal sealed interface ScopeValue {
    data class Radius(val scope: LookupScope) : ScopeValue

    data class World(val name: String) : ScopeValue

    data object Server : ScopeValue
}
