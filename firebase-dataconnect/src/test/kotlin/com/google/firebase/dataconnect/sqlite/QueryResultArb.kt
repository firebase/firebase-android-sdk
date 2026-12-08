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

@file:OptIn(DelicateKotest::class)

package com.google.firebase.dataconnect.sqlite

import com.google.firebase.dataconnect.DataConnectPathComparator
import com.google.firebase.dataconnect.emptyDataConnectPath
import com.google.firebase.dataconnect.sqlite.QueryResultArb.EntityRepeatPolicy
import com.google.firebase.dataconnect.testutil.DataConnectPath
import com.google.firebase.dataconnect.testutil.isStructValue
import com.google.firebase.dataconnect.testutil.map
import com.google.firebase.dataconnect.testutil.property.arbitrary.ProtoArb
import com.google.firebase.dataconnect.testutil.property.arbitrary.RememberArb
import com.google.firebase.dataconnect.testutil.property.arbitrary.next
import com.google.firebase.dataconnect.testutil.property.arbitrary.proto
import com.google.firebase.dataconnect.testutil.property.arbitrary.struct
import com.google.firebase.dataconnect.testutil.property.arbitrary.structKey
import com.google.firebase.dataconnect.testutil.property.arbitrary.valueOfKind
import com.google.firebase.dataconnect.testutil.registerDataConnectKotestPrinters
import com.google.firebase.dataconnect.testutil.shouldBe
import com.google.firebase.dataconnect.testutil.shouldContainWithNonAbuttingText
import com.google.firebase.dataconnect.testutil.shouldContainWithNonAbuttingTextIgnoringCase
import com.google.firebase.dataconnect.testutil.toPrintFriendlyMap
import com.google.firebase.dataconnect.testutil.walk
import com.google.firebase.dataconnect.testutil.withAddedField
import com.google.firebase.dataconnect.toEntityPathProto
import com.google.firebase.dataconnect.toPathString
import com.google.firebase.dataconnect.util.ProtoUtil.toCompactString
import com.google.firebase.dataconnect.util.ProtoUtil.toValueProto
import com.google.firebase.dataconnect.withAddedListIndex
import com.google.protobuf.ListValue
import com.google.protobuf.Struct
import com.google.protobuf.Value
import google.firebase.dataconnect.proto.kotlinsdk.Entity as EntityProto
import google.firebase.dataconnect.proto.kotlinsdk.EntityList as EntityListProto
import google.firebase.dataconnect.proto.kotlinsdk.EntityOrEntityList as EntityOrEntityListProto
import google.firebase.dataconnect.proto.kotlinsdk.QueryResult as QueryResultProto
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.print.print
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.DelicateKotest
import io.kotest.common.ExperimentalKotest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.EdgeConfig
import io.kotest.property.PropTestConfig
import io.kotest.property.RandomSource
import io.kotest.property.ShrinkingMode
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.distinct
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.filterNot
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.intRange
import io.kotest.property.arbitrary.negativeInt
import io.kotest.property.arbitrary.of
import io.kotest.property.asSample
import io.kotest.property.checkAll
import kotlin.random.Random
import kotlin.random.nextInt
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

/**
 * An [Arb] that generates [QueryResultProto] objects.
 *
 * Each sample contains a [QueryResultProto] and its "hydrated" [Struct] representation, along with
 * mappings that link paths to their corresponding entities within the hydrated structure. This
 * facilitates testing of logic that dehydrates and rehydrates query results.
 *
 * The generator intelligently places entities and entity lists at random paths within the
 * dehydrated struct, ensuring a wide variety of test cases, including nested entities and entity
 * lists.
 *
 * @param entityCountRange The number of entities to generate in each sample.
 * @param structKeyArb Generator used to generate keys for [Struct] fields.
 * @param entityIdArb Generator used to entity IDs.
 * @param structArb Generator used to generate the base [Struct] instances.
 * @param entityArb Generator used to generate the entity [Struct] instances.
 */
internal class QueryResultArb(
  entityCountRange: IntRange,
  private val structKeyArb: Arb<String> = Arb.proto.structKey(length = 4),
  private val entityIdArb: Arb<String> = structKeyArb,
  private val structArb: Arb<ProtoArb.StructInfo> = Arb.proto.struct(key = structKeyArb),
  private val entityArb: Arb<ProtoArb.StructInfo> = structArb,
  private val entityRepeatPolicy: EntityRepeatPolicy = EntityRepeatPolicy.INTRA_SAMPLE,
) : Arb<QueryResultArb.Sample>() {

  enum class EntityRepeatPolicy {
    INTRA_SAMPLE,
    INTER_SAMPLE,
    INTER_SAMPLE_MUTATED,
  }

  data class Sample(
    val hydratedStruct: Struct,
    val entityByPath: Map<DataConnectPath, EntityIdStructPair>,
    val entityListPaths: Set<DataConnectPath>,
    val entityStructById: Map<String, Struct>,
    val queryResultProto: QueryResultProto,
    val edgeCases: Set<EdgeCase>,
  ) {
    fun getEntityIdForPath(path: DataConnectPath): String? = entityByPath[path]?.entityId

    enum class EdgeCase(
      val applicableWithEntityRepeatPolicies: Set<EntityRepeatPolicy> =
        EntityRepeatPolicy.entries.toSet()
    ) {
      EntityCount,
      DehydratedStruct,
      EntityStruct,
      EntityList,
      EntityListSize,
      EntityIdRepeat,
      EntityPruneKeyCount,
      FieldMutateCount(setOf(EntityRepeatPolicy.INTER_SAMPLE_MUTATED)),
      MutatedValue(setOf(EntityRepeatPolicy.INTER_SAMPLE_MUTATED));

      companion object {

        fun entriesApplicableWith(entityRepeatPolicy: EntityRepeatPolicy): List<EdgeCase> =
          entries.filter {
            entityRepeatPolicy in it.applicableWithEntityRepeatPolicies
          }
      }
    }

    override fun toString(): String {
      val entityByPathStr = entityByPath.toPrintFriendlyMap().print().value
      val entityListPathsStr =
        entityListPaths
          .sortedWith(DataConnectPathComparator)
          .map { it.toPathString() }
          .print()
          .value
      val entityStructByIdStr =
        entityStructById.mapValues { it.value.toCompactString() }.toSortedMap().print().value
      return "QueryResultArb.Sample(" +
        "hydratedStruct=${hydratedStruct.print().value}, " +
        "entityByPath.size=${entityByPath.size}, " +
        "entityByPath=$entityByPathStr, " +
        "entityListPaths.size=${entityListPaths.size}, " +
        "entityListPaths=$entityListPathsStr, " +
        "entityStructById.size=${entityStructById.size}, " +
        "entityStructById=$entityStructByIdStr, " +
        "queryResultProto=${queryResultProto.print().value}, " +
        "edgeCases.size=${edgeCases.size}, " +
        "edgeCases=${edgeCases.map { it.name }.sorted().print().value})"
    }
  }

  override fun sample(rs: RandomSource) = generate(rs, edgeCases = emptySet()).asSample()

  override fun edgecase(rs: RandomSource): Sample {
    val edgeCases =
      Sample.EdgeCase.entriesApplicableWith(entityRepeatPolicy).let { allEdgeCases ->
        val edgeCaseCount = rs.random.nextInt(1..allEdgeCases.size)
        allEdgeCases.shuffled(rs.random).take(edgeCaseCount).toSet()
      }
    return generate(rs, edgeCases = edgeCases)
  }

  private val entityCountArb =
    Arb.int(
      entityCountRange.also {
        require(!it.isEmpty()) { "entityCountRange is empty: $it" }
        require(it.first >= 0) {
          "entityCountRange.first is ${it.first}, but is must be greater than or equal to zero " +
            "(entityCountRange=$it)"
        }
      }
    )

  private fun generate(rs: RandomSource, edgeCases: Set<Sample.EdgeCase>): Sample {
    fun Set<Sample.EdgeCase>.probability(edgeCase: Sample.EdgeCase): Float =
      if (edgeCase in this) 1.0f else rs.random.nextFloat()

    val entityCountEdgeCaseProbability = edgeCases.probability(Sample.EdgeCase.EntityCount)
    val dehydratedStructEdgeCaseProbability =
      edgeCases.probability(Sample.EdgeCase.DehydratedStruct)
    val entityStructEdgeCaseProbability = edgeCases.probability(Sample.EdgeCase.EntityStruct)
    val entityListProbability = edgeCases.probability(Sample.EdgeCase.EntityList)
    val entityListSizeEdgeCaseProbability = edgeCases.probability(Sample.EdgeCase.EntityListSize)
    val entityIdRepeatProbability = edgeCases.probability(Sample.EdgeCase.EntityIdRepeat)
    val entityPruneKeyCountEdgeCaseProbability =
      edgeCases.probability(Sample.EdgeCase.EntityPruneKeyCount)
    val fieldMutateCountEdgeCaseProbability =
      edgeCases.probability(Sample.EdgeCase.FieldMutateCount)
    val mutatedValueEdgeCaseProbability = edgeCases.probability(Sample.EdgeCase.MutatedValue)

    val (entities, entityStructById) =
      generateEntities(
        rs,
        entityCountEdgeCaseProbability = entityCountEdgeCaseProbability,
        entityIdRepeatProbability = entityIdRepeatProbability,
        entityStructEdgeCaseProbability = entityStructEdgeCaseProbability,
        entityPruneKeyCountEdgeCaseProbability = entityPruneKeyCountEdgeCaseProbability,
        fieldMutateCountEdgeCaseProbability = fieldMutateCountEdgeCaseProbability,
        mutatedValueEdgeCaseProbability = mutatedValueEdgeCaseProbability,
      )

    val (
      hydratedStruct,
      entityByPath,
      entityListPaths,
      queryResultProto,
    ) = generateHydratedStruct(
      rs,
      entities = entities,
      dehydratedStructEdgeCaseProbability = dehydratedStructEdgeCaseProbability,
      entityListProbability = entityListProbability,
      entityListSizeEdgeCaseProbability = entityListSizeEdgeCaseProbability,
    )

    return Sample(
      hydratedStruct = hydratedStruct,
      entityByPath = entityByPath,
      entityListPaths = entityListPaths,
      entityStructById = entityStructById,
      queryResultProto = queryResultProto,
      edgeCases = edgeCases,
    )
  }

  private val memoizedEntityStructById: MutableMap<String, Struct>? = run {
    when (entityRepeatPolicy) {
      EntityRepeatPolicy.INTRA_SAMPLE -> null
      EntityRepeatPolicy.INTER_SAMPLE,
      EntityRepeatPolicy.INTER_SAMPLE_MUTATED -> mutableMapOf()
    }
  }

  private data class GenerateEntitiesResult(
    val entities: List<EntityIdStructPair>,
    val entityStructById: Map<String, Struct>,
  )

  private fun generateEntities(
    rs: RandomSource,
    entityCountEdgeCaseProbability: Float,
    entityIdRepeatProbability: Float,
    entityStructEdgeCaseProbability: Float,
    entityPruneKeyCountEdgeCaseProbability: Float,
    fieldMutateCountEdgeCaseProbability: Float,
    mutatedValueEdgeCaseProbability: Float,
  ): GenerateEntitiesResult {
    val entityCount = entityCountArb.next(rs, entityCountEdgeCaseProbability)
    check(entityCount >= 0)

    val memoizedEntityIds =
      memoizedEntityStructById?.keys?.shuffled(rs.random)?.toMutableList() ?: mutableListOf()
    val entityStructById = mutableMapOf<String, Struct>()

    fun Struct.withPrunedFields(): Struct {
      val candidatePruneKeys = fieldsMap.keys.shuffled(rs.random)
      val pruneKeyCount =
        Arb.int(0..candidatePruneKeys.size).next(rs, entityPruneKeyCountEdgeCaseProbability)

      val pruneKeys = candidatePruneKeys.take(pruneKeyCount)
      if (pruneKeys.isEmpty()) {
        return this
      }

      val prunedStructBuilder = toBuilder()
      pruneKeys.forEach { prunedStructBuilder.removeFields(it) }
      return prunedStructBuilder.build()
    }

    fun Random.nextShouldRepeatEntityId(): Boolean =
      entityStructById.isNotEmpty() && nextFloat() < entityIdRepeatProbability

    fun generateEntity(): EntityIdStructPair {
      val entityId =
        if (rs.random.nextShouldRepeatEntityId()) {
          entityStructById.keys.random(rs.random)
        } else if (memoizedEntityIds.isNotEmpty()) {
          memoizedEntityIds.removeLast()
        } else {
          entityIdArb.sample(rs).value
        }

      return if (entityId in entityStructById) {
        val entityStruct = entityStructById[entityId]!!
        val prunedEntityStruct = entityStruct.withPrunedFields()
        EntityIdStructPair(entityId, prunedEntityStruct)
      } else if (memoizedEntityStructById === null || entityId !in memoizedEntityStructById) {
        val entityStruct = entityArb.next(rs, entityStructEdgeCaseProbability).struct
        entityStructById[entityId] = entityStruct
        memoizedEntityStructById?.put(entityId, entityStruct)
        EntityIdStructPair(entityId, entityStruct)
      } else {
        val entityStruct = memoizedEntityStructById[entityId]!!
        val prunedEntityStruct = entityStruct.withPrunedFields()

        val prunedMutatedEntityStruct =
          if (entityRepeatPolicy != EntityRepeatPolicy.INTER_SAMPLE_MUTATED) {
            prunedEntityStruct
          } else {
            val fields = prunedEntityStruct.fieldsMap.keys.shuffled(rs.random)
            val fieldMutateCount =
              Arb.int(0..fields.size).next(rs, fieldMutateCountEdgeCaseProbability)
            val fieldsToMutate = fields.take(fieldMutateCount)
            val mutatedEntityStructBuilder = entityStruct.toBuilder()
            val prunedMutatedEntityStructBuilder = prunedEntityStruct.toBuilder()
            fieldsToMutate.forEach { fieldToMutate ->
              val oldValue = mutatedEntityStructBuilder.getFieldsOrThrow(fieldToMutate)
              val newValue =
                Arb.proto.valueOfKind(oldValue.kindCase).next(rs, mutatedValueEdgeCaseProbability)
              mutatedEntityStructBuilder.putFields(fieldToMutate, newValue)
              prunedMutatedEntityStructBuilder.putFields(fieldToMutate, newValue)
            }
            memoizedEntityStructById[entityId] = mutatedEntityStructBuilder.build()
            prunedMutatedEntityStructBuilder.build()
          }

        entityStructById[entityId] = prunedMutatedEntityStruct
        EntityIdStructPair(entityId, prunedMutatedEntityStruct)
      }
    }

    val entities = List(entityCount) { generateEntity() }

    return GenerateEntitiesResult(entities, entityStructById.toMap())
  }

  private data class GenerateHydratedStructResult(
    val hydratedStruct: Struct,
    val entityByPath: Map<DataConnectPath, EntityIdStructPair>,
    val entityListPaths: Set<DataConnectPath>,
    val queryResultProto: QueryResultProto,
  )

  private fun generateHydratedStruct(
    rs: RandomSource,
    entities: List<EntityIdStructPair>,
    dehydratedStructEdgeCaseProbability: Float,
    entityListProbability: Float,
    entityListSizeEdgeCaseProbability: Float,
  ): GenerateHydratedStructResult {
    val dehydratedStruct = structArb.next(rs, dehydratedStructEdgeCaseProbability).struct
    var hydratedStruct = dehydratedStruct
    val entityByPath = mutableMapOf<DataConnectPath, EntityIdStructPair>()
    val entityListPaths = mutableSetOf<DataConnectPath>()
    val queryResultProtoBuilder = QueryResultProto.newBuilder()
    queryResultProtoBuilder.setStruct(dehydratedStruct)

    fun Struct.Builder.generateUnsetFieldName(): String {
      while (true) {
        val key = structKeyArb.sample(rs).value
        if (!containsFields(key)) {
          return key
        }
      }
    }

    fun Struct.withInsertedValue(value: Value): Pair<Struct, DataConnectPath> {
      val candidateInsertionPaths = buildList {
        add(emptyDataConnectPath())
        addAll(entityByPath.keys)
        sortWith(DataConnectPathComparator) // Sort so that the Arb is deterministic
      }
      val insertionPath = candidateInsertionPaths.random(rs.random)

      var entityPath: DataConnectPath? = null
      val newStruct = map { path, valueAtPath ->
        if (path != insertionPath) {
          valueAtPath
        } else {
          check(valueAtPath.isStructValue)
          valueAtPath.structValue.toBuilder().run {
            check(entityPath === null)
            val insertField = generateUnsetFieldName()
            entityPath = insertionPath.withAddedField(insertField)
            putFields(insertField, value).build().toValueProto()
          }
        }
      }

      checkNotNull(entityPath)
      return Pair(newStruct, entityPath)
    }

    var entityIndex = 0
    while (entityIndex < entities.size) {
      val isEntityList = rs.random.nextFloat() < entityListProbability
      val entityOrEntityListProto: EntityOrEntityListProto =
        if (!isEntityList) {
          val entity = entities[entityIndex++]
          val (newHydratedStruct, entityPath) =
            hydratedStruct.withInsertedValue(entity.struct.toValueProto())
          hydratedStruct = newHydratedStruct
          entityByPath[entityPath] = entity

          val entityProto =
            EntityProto.newBuilder().let { entityProtoBuilder ->
              entityProtoBuilder.setEntityId(entity.entityId)
              entityProtoBuilder.addAllFields(entity.struct.fieldsMap.keys)
              entityProtoBuilder.build()
            }
          EntityOrEntityListProto.newBuilder()
            .setEntity(entityProto)
            .setPath(entityPath.toEntityPathProto())
            .build()
        } else {
          val entitiesRemaining = entities.size - entityIndex
          val entityListSize =
            Arb.int(1..entitiesRemaining).next(rs, entityListSizeEdgeCaseProbability)
          val entitiesInEntityList = entities.subList(entityIndex, entityIndex + entityListSize)
          entityIndex += entityListSize

          val listValue =
            ListValue.newBuilder()
              .addAllValues(entitiesInEntityList.map { it.struct.toValueProto() })
              .build()
          val (newHydratedStruct, entityListPath) =
            hydratedStruct.withInsertedValue(listValue.toValueProto())
          hydratedStruct = newHydratedStruct

          entityListPaths.add(entityListPath)
          entitiesInEntityList.mapIndexed { index, entity ->
            entityByPath[entityListPath.withAddedListIndex(index)] = entity
          }

          val entityListProto =
            EntityListProto.newBuilder()
              .addAllEntities(
                entitiesInEntityList.map {
                  EntityProto.newBuilder()
                    .setEntityId(it.entityId)
                    .addAllFields(it.struct.fieldsMap.keys)
                    .build()
                }
              )
              .build()

          EntityOrEntityListProto.newBuilder()
            .setEntityList(entityListProto)
            .setPath(entityListPath.toEntityPathProto())
            .build()
        }

      queryResultProtoBuilder.addEntities(entityOrEntityListProto)
    }

    return GenerateHydratedStructResult(
      hydratedStruct = hydratedStruct,
      entityByPath = entityByPath.toMap(),
      entityListPaths = entityListPaths.toSet(),
      queryResultProto = queryResultProtoBuilder.build(),
    )
  }
}

class QueryResultArbUnitTest {

  @Before
  fun registerPrinters() {
    registerDataConnectKotestPrinters()
  }

  @Test
  fun `QueryResultArb should respect the given entityCountRange`() = runTest {
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.bind()

      sample.entityByPath.size shouldBeInRange entityCountRange
    }
  }

  @Test
  fun `QueryResultArb should throw on empty entityCountRange`() = runTest {
    checkAll(propTestConfig, Arb.int()) { rangeFirst ->
      val emptyRange = rangeFirst until rangeFirst

      val exception =
        shouldThrow<IllegalArgumentException> { QueryResultArb(entityCountRange = emptyRange) }

      assertSoftly {
        exception.message shouldContainWithNonAbuttingText emptyRange.toString()
        exception.message shouldContainWithNonAbuttingTextIgnoringCase "empty"
      }
    }
  }

  @Test
  fun `QueryResultArb should throw on negative entityCountRange first`() = runTest {
    val intRangeWithNegativeFirstArb =
      Arb.bind(Arb.negativeInt(), Arb.int()) { negativeInt, int ->
        if (negativeInt < int) negativeInt..int else int..negativeInt
      }
    checkAll(propTestConfig, intRangeWithNegativeFirstArb) { entityCountRangeWithNegativeFirst ->
      val exception =
        shouldThrow<IllegalArgumentException> {
          QueryResultArb(entityCountRange = entityCountRangeWithNegativeFirst)
        }

      assertSoftly {
        exception.message shouldContainWithNonAbuttingText
          entityCountRangeWithNegativeFirst.toString()
        exception.message shouldContainWithNonAbuttingText
          entityCountRangeWithNegativeFirst.first.toString()
        exception.message shouldContainWithNonAbuttingText "first"
      }
    }
  }

  @Test
  fun `QueryResultArb should respect the given entityIdArb`() = runTest {
    val structKeyArb = Arb.proto.structKey()
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val entityIdArb = RememberArb(structKeyArb)
      val arb =
        QueryResultArb(
          entityCountRange = entityCountRange,
          entityIdArb = entityIdArb,
          entityRepeatPolicy = entityRepeatPolicy,
        )

      val samples = List(5) { arb.bind() }

      val generatedEntityIds = samples.flatMap { it.entityStructById.keys }.toSet()
      generatedEntityIds shouldContainExactlyInAnyOrder entityIdArb.generatedValues.toSet()
    }
  }

  @Test
  fun `QueryResultArb should respect the given structArb`() = runTest {
    val structArb = Arb.proto.struct()
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val structArb = RememberArb(structArb)
      val arb =
        QueryResultArb(
          entityCountRange = entityCountRange,
          structArb = structArb,
          entityRepeatPolicy = entityRepeatPolicy,
        )

      val sample = arb.bind()

      val generatedStructs = structArb.generatedValues.map { it.struct }
      assertSoftly {
        withClue("sample.queryResultProto.struct") {
          sample.queryResultProto.struct shouldBeIn generatedStructs
        }
        sample.entityStructById.entries.forEachIndexed { index, (entityId, entityStruct) ->
          withClue("sample.entityStructById[\"$entityId\"], index=$index") {
            entityStruct shouldBeIn generatedStructs
          }
        }
      }
    }
  }

  @Test
  fun `QueryResultArb should respect the given entityArb`() = runTest {
    val structArb = Arb.proto.struct()
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val structArb = RememberArb(structArb)
      val entityArb = RememberArb(structArb)
      val arb =
        QueryResultArb(
          entityCountRange = entityCountRange,
          structArb = structArb,
          entityArb = entityArb,
          entityRepeatPolicy = entityRepeatPolicy,
        )

      val sample = arb.bind()

      assertSoftly {
        withClue("sample.queryResultProto.struct") {
          val generatedStructs = structArb.generatedValues.map { it.struct }
          sample.queryResultProto.struct shouldBeIn generatedStructs
        }
        val generatedEntities = entityArb.generatedValues.map { it.struct }
        sample.entityStructById.entries.forEachIndexed { index, (entityId, entityStruct) ->
          withClue("sample.entityStructById[\"$entityId\"], index=$index") {
            entityStruct shouldBeIn generatedEntities
          }
        }
      }
    }
  }

  @Test
  fun `QueryResultArb sample() should generate samples with empty edge case set`() = runTest {
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.sample(randomSource()).value

      sample.edgeCases.shouldBeEmpty()
    }
  }

  @Test
  fun `QueryResultArb edgecase() should generate samples with non-empty edge case set`() = runTest {
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.edgecase(randomSource())

      sample.edgeCases.shouldNotBeEmpty()
    }
  }

  @Test
  fun `QueryResultArb should generate unique entity IDs sometimes`() = runTest {
    var uniqueEntityIdsCount = 0
    var nonUniqueEntityIdsCount = 0

    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.bind()

      val entityIds = sample.entityByPath.values.map { it.entityId }
      if (entityIds == entityIds.distinct()) {
        uniqueEntityIdsCount++
      } else {
        nonUniqueEntityIdsCount++
      }
    }

    assertSoftly {
      withClue("uniqueEntityIdsCount") { uniqueEntityIdsCount shouldBeGreaterThan 0 }
      withClue("nonUniqueEntityIdsCount") { nonUniqueEntityIdsCount shouldBeGreaterThan 0 }
    }
  }

  @Test
  fun `QueryResultArb should generate entity lists sometimes`() = runTest {
    var entityListCount = 0
    var nonEntityListCount = 0

    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.bind()

      if (sample.entityListPaths.isEmpty()) {
        nonEntityListCount++
      } else {
        entityListCount++
      }
    }

    assertSoftly {
      withClue("entityListCount") { entityListCount shouldBeGreaterThan 0 }
      withClue("nonEntityListCount") { nonEntityListCount shouldBeGreaterThan 0 }
    }
  }

  @Test
  fun `QueryResultArb should generate nested entities sometimes`() = runTest {
    var nestedEntityCount = 0
    var nonNestedEntityCount = 0

    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.bind()

      val hasNestedEntity =
        sample.entityByPath.keys.any { path ->
          sample.entityByPath.keys.filterAncestorOf(path).isNotEmpty()
        }
      if (hasNestedEntity) {
        nestedEntityCount++
      } else {
        nonNestedEntityCount++
      }
    }

    assertSoftly {
      withClue("nestedEntityCount") { nestedEntityCount shouldBeGreaterThan 0 }
      withClue("nonNestedEntityCount") { nonNestedEntityCount shouldBeGreaterThan 0 }
    }
  }

  @Test
  fun `QueryResultArb should generate correct entityListPaths`() = runTest {
    checkAll(
      propTestConfig,
      Arb.intRange(0..5).filterNot { it.isEmpty() },
      Arb.enum<EntityRepeatPolicy>(),
    ) { entityCountRange, entityRepeatPolicy ->
      val arb =
        QueryResultArb(entityCountRange = entityCountRange, entityRepeatPolicy = entityRepeatPolicy)

      val sample = arb.bind()

      assertSoftly {
        sample.entityListPaths.forEach { entityListPath ->
          withClue("entityListPath=${entityListPath.toPathString()}") {
            sample.shouldBeEntityList(entityListPath)
          }
        }
      }
    }
  }

  @Test
  fun `QueryResultArb with EntityRepeatPolicy INTRA_SAMPLE should not repeat entity IDs across samples`() =
    runTest {
      val structKeyArb = Arb.proto.structKey().distinct()
      val generatedEntityIds = mutableListOf<String>()

      checkAll(propTestConfig, Arb.intRange(0..5).filterNot { it.isEmpty() }) { entityCountRange ->
        val arb =
          QueryResultArb(
            entityCountRange = entityCountRange,
            structKeyArb = structKeyArb,
            entityRepeatPolicy = EntityRepeatPolicy.INTRA_SAMPLE,
          )

        repeat(5) {
          val sample = arb.bind()
          generatedEntityIds.addAll(sample.entityStructById.keys)
        }
      }

      generatedEntityIds.shouldBeUnique()
    }

  @Test
  fun `QueryResultArb with EntityRepeatPolicy INTER_SAMPLE and INTER_SAMPLE_MUTATED should repeat entity IDs across samples`() =
    runTest {
      val entityRepeatPolicyArb =
        Arb.of(EntityRepeatPolicy.INTER_SAMPLE, EntityRepeatPolicy.INTER_SAMPLE_MUTATED)
      checkAll(
        propTestConfig,
        Arb.intRange(0..5).filterNot { it.isEmpty() },
        entityRepeatPolicyArb,
      ) { entityCountRange, entityRepeatPolicy ->
        val arb =
          QueryResultArb(
            entityCountRange = entityCountRange,
            entityRepeatPolicy = entityRepeatPolicy,
          )

        val generatedEntityIds = mutableSetOf<String>()
        repeat(10) {
          val sample = arb.bind()
          generatedEntityIds.addAll(sample.entityStructById.keys)
        }

        assertSoftly {
          withClue("generatedEntityIds.size") {
            generatedEntityIds.size shouldBeLessThanOrEqual entityCountRange.last
          }
        }
      }
    }

  @Test
  fun `QueryResultArb with EntityRepeatPolicy INTER_SAMPLE should repeat entity structs across samples`() =
    runTest {
      checkAll(propTestConfig, Arb.intRange(0..5).filterNot { it.isEmpty() }) { entityCountRange ->
        val arb =
          QueryResultArb(
            entityCountRange = entityCountRange,
            entityRepeatPolicy = EntityRepeatPolicy.INTER_SAMPLE,
          )

        val samples = List(10) { arb.bind() }

        val generatedEntitiesByEntityId =
          samples
            .flatMap { it.entityStructById.entries }
            .groupBy(keySelector = { it.key }, valueTransform = { it.value })
        generatedEntitiesByEntityId.entries.forEach { (entityId, entityStructs) ->
          withClue("entityId=$entityId") { entityStructs.shouldBeConsistent() }
        }
      }
    }

  @Test
  fun `QueryResultArb with EntityRepeatPolicy INTER_SAMPLE_MUTATED should mutate entity structs across samples`() =
    runTest {
      var mutationCount = 0

      checkAll(propTestConfig, Arb.intRange(0..5).filterNot { it.isEmpty() }) { entityCountRange ->
        val arb =
          QueryResultArb(
            entityCountRange = entityCountRange,
            entityRepeatPolicy = EntityRepeatPolicy.INTER_SAMPLE_MUTATED,
          )

        val samples = List(10) { arb.bind() }

        val generatedEntitiesByEntityId =
          samples
            .flatMap { it.entityStructById.entries }
            .groupBy(keySelector = { it.key }, valueTransform = { it.value })
        generatedEntitiesByEntityId.entries.forEach { (entityId, entityStructs) ->
          withClue("entityId=$entityId") {
            val valuesByField =
              entityStructs
                .flatMap { entityStruct ->
                  entityStruct.fieldsMap.entries.map { it.key to it.value }
                }
                .groupBy(keySelector = { it.first }, valueTransform = { it.second })
            valuesByField.entries.forEach { (field, values) ->
              withClue("field=$field") {
                values.map { it.kindCase }.distinct() shouldHaveSize 1
                if (values.distinct().size > 1) {
                  mutationCount++
                }
              }
            }
          }
        }
      }

      withClue("mutationCount") { mutationCount shouldBeGreaterThan 0 }
    }

  @Test
  fun `QueryResultArb with EntityRepeatPolicy INTER_SAMPLE_MUTATED should not mutate entity structs within samples`() =
    runTest {
      checkAll(propTestConfig, Arb.intRange(0..5).filterNot { it.isEmpty() }) { entityCountRange ->
        val arb =
          QueryResultArb(
            entityCountRange = entityCountRange,
            entityRepeatPolicy = EntityRepeatPolicy.INTER_SAMPLE_MUTATED,
          )

        val samples = List(10) { arb.bind() }

        samples.forEachIndexed { sampleIndex, sample ->
          withClue("sampleIndex=$sampleIndex") {
            val entityStructsById =
              sample.entityByPath.values.groupBy(
                keySelector = { it.entityId },
                valueTransform = { it.struct },
              )
            entityStructsById.entries.forEach { (entityId, entityStructs) ->
              withClue("entityId=$entityId") { entityStructs.shouldBeConsistent() }
            }
          }
        }
      }
    }
}

@OptIn(ExperimentalKotest::class)
private val propTestConfig =
  PropTestConfig(
    iterations = 200,
    edgeConfig = EdgeConfig(edgecasesGenerationProbability = 0.33),
    shrinkingMode = ShrinkingMode.Off,
  )

/**
 * Returns a [Sequence] of all ancestor paths for this path, starting from the immediate parent and
 * moving up to the root.
 *
 * For example, for the path `a.b.c`, this will yield `a.b`, then `a`, then ``.
 */
private fun DataConnectPath.ancestors(): Sequence<DataConnectPath> = sequence {
  var path = this@ancestors
  while (path.isNotEmpty()) {
    path = path.dropLast(1)
    yield(path)
  }
}

/**
 * Filters this [Iterable] to only include paths that are ancestors of the given [path].
 *
 * This function uses [ancestors] to determine the set of valid ancestors and returns a [List]
 * containing only the paths from the receiver that are present in the ancestor path set.
 */
private fun Iterable<DataConnectPath>.filterAncestorOf(
  path: DataConnectPath
): List<DataConnectPath> {
  val ancestors = path.ancestors().toSet()
  return filter { it in ancestors }
}

/**
 * Asserts that the value at the given [path] within the `hydratedStruct` is a non-empty list of
 * entities.
 */
private fun QueryResultArb.Sample.shouldBeEntityList(path: DataConnectPath) {
  val entityListValue = hydratedStruct.walk().filter { it.path == path }.single().value
  entityListValue.kindCase shouldBe Value.KindCase.LIST_VALUE

  val entityList = entityListValue.listValue
  withClue("entityList.valuesCount") { entityList.valuesCount shouldBeGreaterThan 0 }

  repeat(entityList.valuesCount) { entityListIndex ->
    withClue("entityListIndex=$entityListIndex") {
      val entityListElement = entityList.getValues(entityListIndex)
      entityListElement.kindCase shouldBe Value.KindCase.STRUCT_VALUE
      val entityListElementPath = path.withAddedListIndex(entityListIndex)
      entityByPath shouldContainKey entityListElementPath
    }
  }
}

private fun List<Struct>.shouldBeConsistent() {
  val referenceStruct =
    Struct.newBuilder().let { referenceStructBuilder ->
      forEach { referenceStructBuilder.putAllFields(it.fieldsMap) }
      referenceStructBuilder.build()
    }

  fun referenceStructWithFields(fields: Collection<String>): Struct {
    val builder = referenceStruct.toBuilder()
    referenceStruct.fieldsMap.keys.forEach { field ->
      if (field !in fields) {
        builder.removeFields(field)
      }
    }
    return builder.build()
  }

  forEachIndexed { index, struct ->
    withClue("index=$index") {
      val expectedStruct = referenceStructWithFields(struct.fieldsMap.keys)
      struct shouldBe expectedStruct
    }
  }
}
