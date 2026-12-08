/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.firebase.dataconnect.sqlite

import com.google.firebase.dataconnect.DataConnectPath
import com.google.firebase.dataconnect.toDataConnectPath
import com.google.firebase.dataconnect.toPathString
import com.google.firebase.dataconnect.util.ProtoGraft.withGraftedInValues
import com.google.firebase.dataconnect.util.ProtoUtil.toValueProto
import com.google.firebase.dataconnect.withAddedListIndex
import com.google.protobuf.ListValue
import com.google.protobuf.Struct
import com.google.protobuf.Value
import google.firebase.dataconnect.proto.kotlinsdk.Entity as EntityProto
import google.firebase.dataconnect.proto.kotlinsdk.EntityOrEntityList as EntityOrEntityListProto
import google.firebase.dataconnect.proto.kotlinsdk.QueryResult as QueryResultProto

internal fun rehydrateQueryResult(
  dehydratedQueryResult: QueryResultProto,
  dehydratedEntityStructById: Map<String, Struct>,
): Struct {
  val struct = dehydratedQueryResult.struct
  if (dehydratedQueryResult.entitiesCount == 0) {
    return struct
  }

  val rehydratedEntityById: Map<DataConnectPath, Value> =
    dehydratedQueryResult.entitiesList.toRehydratedEntityByIdMap(dehydratedEntityStructById)

  return struct.withGraftedInValues(rehydratedEntityById)
}

private fun List<EntityOrEntityListProto>.toRehydratedEntityByIdMap(
  dehydratedEntityStructById: Map<String, Struct>
): Map<DataConnectPath, Value> = buildMap {
  this@toRehydratedEntityByIdMap.forEach { entityOrEntityList: EntityOrEntityListProto ->
    updateWithRehydratedEntity(entityOrEntityList, dehydratedEntityStructById)
  }
}

private fun MutableMap<DataConnectPath, Value>.updateWithRehydratedEntity(
  proto: EntityOrEntityListProto,
  dehydratedEntityStructById: Map<String, Struct>,
) {
  val dataConnectPath: DataConnectPath = proto.path.toDataConnectPath()

  when (proto.kindCase) {
    EntityOrEntityListProto.KindCase.ENTITY -> {
      val rehydratedEntity = proto.entity.rehydrate(dataConnectPath, dehydratedEntityStructById)
      put(dataConnectPath, rehydratedEntity.toValueProto())
    }
    EntityOrEntityListProto.KindCase.ENTITYLIST -> {
      val listValueBuilder = ListValue.newBuilder()
      proto.entityList.entitiesList.forEachIndexed { listIndex, entity ->
        val listElementPath = dataConnectPath.withAddedListIndex(listIndex)
        val rehydratedEntity = entity.rehydrate(listElementPath, dehydratedEntityStructById)
        listValueBuilder.addValues(rehydratedEntity.toValueProto())
      }
      put(dataConnectPath, listValueBuilder.build().toValueProto())
    }
    EntityOrEntityListProto.KindCase.KIND_NOT_SET -> {}
  }
}

private fun EntityProto.rehydrate(
  path: DataConnectPath,
  dehydratedEntityStructById: Map<String, Struct>,
): Struct {
  val struct =
    dehydratedEntityStructById[entityId]
      ?: throw EntityIdNotFoundException(
        "entity with ID $entityId path=${path.toPathString()} not found [f9tcr9fvmg]"
      )

  val expectedFields = fieldsList.toSet()
  val fieldValueByName: Map<String, Value> = struct.fieldsMap
  if (fieldValueByName.keys.toSet() == expectedFields) {
    return struct
  }

  val structBuilder = Struct.newBuilder()
  val missingFields = mutableSetOf<String>()
  expectedFields.forEach { expectedField ->
    val fieldValue = fieldValueByName[expectedField]
    if (fieldValue === null) {
      missingFields.add(expectedField)
    } else {
      structBuilder.putFields(expectedField, fieldValue)
    }
  }

  if (missingFields.isNotEmpty()) {
    throw EntityMissingFieldsException(
      "entity with ID $entityId for path=${path.toPathString()} " +
        "is missing ${missingFields.size} of ${expectedFields.size} fields: " +
        "${missingFields.sorted().joinToString()} " +
        "(got ${structBuilder.fieldsCount} fields: " +
        "${structBuilder.fieldsMap.keys.sorted().joinToString()}) [nrtmqzdfy3]"
    )
  }

  return structBuilder.build()
}

internal sealed class QueryRefRehydratorException(message: String) : Exception(message)

internal class EntityIdNotFoundException(message: String) : QueryRefRehydratorException(message)

internal class EntityMissingFieldsException(message: String) : QueryRefRehydratorException(message)
