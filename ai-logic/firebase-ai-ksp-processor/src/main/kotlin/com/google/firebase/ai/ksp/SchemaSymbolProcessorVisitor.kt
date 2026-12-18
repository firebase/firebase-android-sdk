/*
 * Copyright 2026 Google LLC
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

package com.google.firebase.ai.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSVisitorVoid
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.writeTo
import javax.annotation.processing.Generated

internal class SchemaSymbolProcessorVisitor(
  private val logger: KSPLogger,
  private val codeGenerator: CodeGenerator,
  private val generateMlKitArtifacts: Boolean = false,
) : KSVisitorVoid() {
  private val numberTypes = setOf("kotlin.Int", "kotlin.Long", "kotlin.Double", "kotlin.Float")

  override fun visitClassDeclaration(classDeclaration: KSClassDeclaration, data: Unit) {
    val isDataClass = classDeclaration.modifiers.contains(Modifier.DATA)
    if (!isDataClass) {
      logger.error("${classDeclaration.qualifiedName} is not a data class")
    }
    val containingFile = classDeclaration.containingFile
    if (containingFile == null) {
      logger.warn("${classDeclaration.qualifiedName} must be in a file in the build, skipping")
      return
    }
    val generatedSchemaFile = generateFileSpec(classDeclaration)
    generatedSchemaFile.writeTo(
      codeGenerator,
      Dependencies(true, containingFile),
    )
    if (generateMlKitArtifacts) {
      val companionFile = generateMlKitCompanionFileSpec(classDeclaration)
      companionFile.writeTo(
        codeGenerator,
        Dependencies(true, containingFile),
      )
      val providerFile = generateMlKitProviderFileSpec(classDeclaration)
      providerFile.writeTo(
        codeGenerator,
        Dependencies(true, containingFile),
      )
    }
  }

  fun generateFileSpec(classDeclaration: KSClassDeclaration): FileSpec {
    val className = classDeclaration.toClassName()
    val simpleNamesJoined = className.simpleNames.joinToString("_")
    return FileSpec.builder(
        className.packageName,
        "${simpleNamesJoined}GeneratedSchema",
      )
      .addImport("com.google.firebase.ai.type", "JsonSchema")
      .addFunction(
        FunSpec.builder("firebaseAISchema")
          .receiver(className.nestedClass("Companion"))
          .returns(
            ClassName("com.google.firebase.ai.type", "JsonSchema").parameterizedBy(className)
          )
          .addAnnotation(Generated::class)
          .addCode(
            CodeBlock.builder()
              .add("return ")
              .add(generateCodeBlockForSchema(type = classDeclaration.asType(emptyList())))
              .build()
          )
          .build()
      )
      .build()
  }

  fun generateCodeBlockForSchema(
    type: KSType,
    description: String? = null,
    name: String? = null,
    parentType: KSType? = null,
    guideAnnotation: KSAnnotation? = null,
  ): CodeBlock {
    val parameterizedName = type.toTypeName() as? ParameterizedTypeName
    val className = parameterizedName?.rawType ?: type.toClassName()
    val qualifiedName = type.declaration.qualifiedName
    if (qualifiedName == null) {
      logger.error("$type has no qualified name.")
      throw RuntimeException()
    }
    val kdocString = type.declaration.docString ?: ""
    val baseKdoc = extractBaseKdoc(kdocString)
    val propertyDocs = extractPropertyKdocs(kdocString)
    val generableClassAnnotation =
      type.annotations.firstOrNull { it.shortName.getShortName() == "Generable" }

    val guideValues =
      getGuideValuesFromAnnotation(
        guideAnnotation,
        getDescriptionFromAnnotations(
          guideAnnotation,
          generableClassAnnotation,
          description,
          baseKdoc,
        ),
      )
    val builder = CodeBlock.builder()
    when (className.canonicalName) {
      "kotlin.Int" -> {
        builder.addStatement("JsonSchema.integer(").indent()
      }
      "kotlin.Long" -> {
        builder.addStatement("JsonSchema.long(").indent()
      }
      "kotlin.Boolean" -> {
        builder.addStatement("JsonSchema.boolean(").indent()
      }
      "kotlin.Float" -> {
        builder.addStatement("JsonSchema.float(").indent()
      }
      "kotlin.Double" -> {
        builder.addStatement("JsonSchema.double(").indent()
      }
      "kotlin.String" -> {
        if (!guideValues.enumValues.isNullOrEmpty()) {
          val enumElements = guideValues.enumValues.joinToString { "%S" }
          builder
            .addStatement("JsonSchema.enumeration(")
            .indent()
            .add("values = listOf(")
            .addStatement(enumElements, *guideValues.enumValues.toTypedArray())
            .addStatement("),")
        } else {
          builder.addStatement("JsonSchema.string(").indent()
        }
      }
      "kotlin.collections.List" -> {

        val listTypeParam = type.arguments.first().type
        if (listTypeParam == null) {
          logger.error(
            "${parentType?.toClassName()?.simpleName?.let { "$it." }}$name must be a" +
              " parameterized list type."
          )
          throw RuntimeException()
        }
        val listParamCodeBlock =
          generateCodeBlockForSchema(
            type = listTypeParam.resolve(),
            parentType = type,
            guideAnnotation =
              if (!guideValues.enumValues.isNullOrEmpty()) guideAnnotation else null,
          )
        builder
          .addStatement("JsonSchema.array(")
          .indent()
          .addStatement("items = ")
          .add(listParamCodeBlock)
          .addStatement(",")
      }
      else -> {
        if ((type.declaration as? KSClassDeclaration)?.classKind == ClassKind.ENUM_CLASS) {
          val enumValues =
            (type.declaration as KSClassDeclaration)
              .declarations
              .filterIsInstance(KSClassDeclaration::class.java)
              .map { it.simpleName.asString() }
              .toList()
          val enumElements = enumValues.joinToString { "%S" }
          builder
            .addStatement("JsonSchema.enumeration(")
            .indent()
            .addStatement("clazz = ${qualifiedName.asString()}::class,")
            .add("values = listOf(")
            .addStatement(enumElements, *enumValues.toTypedArray())
            .addStatement("),")
        } else {
          builder
            .addStatement("JsonSchema.obj(")
            .indent()
            .addStatement("clazz = ${qualifiedName.asString()}::class,")
            .addStatement("properties = mapOf(")
            .indent()
          val properties =
            (type.declaration as KSClassDeclaration).getAllProperties().associate { property ->
              val propertyName = property.simpleName.asString()
              propertyName to
                generateCodeBlockForSchema(
                  type = property.type.resolve(),
                  description = propertyDocs[propertyName],
                  name = propertyName,
                  parentType = type,
                  guideAnnotation =
                    property.annotations.firstOrNull { it.shortName.getShortName() == "Guide" },
                )
            }
          properties.entries.forEach {
            builder
              .addStatement("%S to ", it.key)
              .indent()
              .add(it.value)
              .unindent()
              .addStatement(", ")
          }
          builder.unindent().addStatement("),")
        }
      }
    }
    name?.let { builder.addStatement("title = %S,", it) }
    guideValues.description?.let { builder.addStatement("description = %S,", it) }

    if (
      (guideValues.minimum != null || guideValues.maximum != null) &&
        !numberTypes.contains(className.canonicalName)
    ) {
      logger.warn(
        "${parentType?.toClassName()?.simpleName?.let { "$it." }}$name is not a number type, " +
          "minimum and maximum are not valid parameters to specify in @Guide"
      )
    }
    if (
      (guideValues.minItems != null || guideValues.maxItems != null) &&
        className.canonicalName != "kotlin.collections.List"
    ) {
      logger.warn(
        "${parentType?.toClassName()?.simpleName?.let { "$it." }}$name is not a List type, " +
          "minItems and maxItems are not valid parameters to specify in @Guide"
      )
    }
    if ((guideValues.format != null) && className.canonicalName != "kotlin.String") {
      logger.warn(
        "${parentType?.toClassName()?.simpleName?.let { "$it." }}$name is not a String type, " +
          "format is not a valid parameter to specify in @Guide"
      )
    }
    guideValues.minimum?.let { builder.addStatement("minimum = %L,", it) }
    guideValues.maximum?.let { builder.addStatement("maximum = %L,", it) }
    guideValues.minItems?.let { builder.addStatement("minItems = %L,", it) }

    guideValues.maxItems?.let { builder.addStatement("maxItems = %L,", it) }
    guideValues.format?.let { builder.addStatement("format = %S,", it) }
    builder.addStatement("nullable = %L)", className.isNullable).unindent()
    return builder.build()
  }

  private fun isGenerableClass(type: KSType): Boolean {
    return type.declaration.annotations.any { it.shortName.getShortName() == "Generable" }
  }

  private fun isListOfGenerableClass(type: KSType): Boolean {
    val qualifiedName = type.declaration.qualifiedName?.asString()
    val validListTypes =
      setOf(
        "kotlin.collections.List",
        "java.util.List",
        "kotlin.collections.MutableList",
        "java.util.ArrayList",
        "kotlin.collections.ArrayList",
      )
    if (qualifiedName in validListTypes) {
      val argType = type.arguments.firstOrNull()?.type?.resolve()
      if (argType != null) {
        return isGenerableClass(argType)
      }
    }
    return false
  }

  private fun mapToMlKitCompanionType(type: KSType): TypeName {
    if (isListOfGenerableClass(type)) {
      type.arguments.firstOrNull()?.type?.resolve()?.let { argType ->
        val ksClass = argType.declaration as KSClassDeclaration
        val argClassName =
          ClassName(
            ksClass.packageName.asString(),
            ksClass.getMlKitCompanionClassName(),
          )
        return ClassName("kotlin.collections", "List").parameterizedBy(argClassName)
      }
    } else if (isGenerableClass(type)) {
      val ksClass = type.declaration as KSClassDeclaration
      return ClassName(ksClass.packageName.asString(), ksClass.getMlKitCompanionClassName())
    }
    return type.toTypeName()
  }

  fun generateMlKitCompanionFileSpec(classDeclaration: KSClassDeclaration): FileSpec {
    val packageName = classDeclaration.packageName.asString()
    val companionClassName = classDeclaration.getMlKitCompanionClassName()
    val fileBuilder =
      FileSpec.builder(packageName, companionClassName).addAnnotation(Generated::class)

    val classBuilder = TypeSpec.classBuilder(companionClassName).addModifiers(KModifier.DATA)
    val keepAnnotation = AnnotationSpec.builder(ClassName("androidx.annotation", "Keep")).build()
    classBuilder.addAnnotation(keepAnnotation)

    val generableAnn =
      classDeclaration.annotations.firstOrNull { it.shortName.getShortName() == "Generable" }
    val classDesc = getStringFromAnnotation(generableAnn, "description")
    val mlkitGenerableBuilder =
      AnnotationSpec.builder(ClassName("com.google.mlkit.genai.schema.annotations", "Generable"))
    if (!classDesc.isNullOrEmpty()) {
      mlkitGenerableBuilder.addMember("description = %S", classDesc)
    }
    classBuilder.addAnnotation(mlkitGenerableBuilder.build())

    val primaryConstructor = FunSpec.constructorBuilder()
    val toSdkBuilder =
      FunSpec.builder("toSdk").addAnnotation(keepAnnotation).returns(classDeclaration.toClassName())
    val toSdkArgs = mutableListOf<String>()

    classDeclaration.getAllProperties().forEach { property ->
      val propName = property.simpleName.asString()
      val propType = property.type.resolve()
      val typeName = mapToMlKitCompanionType(propType)

      val paramBuilder = ParameterSpec.builder(propName, typeName)
      val propBuilder = PropertySpec.builder(propName, typeName).initializer(propName)

      val guideAnn = property.annotations.firstOrNull { it.shortName.getShortName() == "Guide" }
      if (guideAnn != null) {
        val guideValues =
          getGuideValuesFromAnnotation(guideAnn, getStringFromAnnotation(guideAnn, "description"))
        val mlkitGuideBuilder =
          AnnotationSpec.builder(ClassName("com.google.mlkit.genai.schema.annotations", "Guide"))
        if (!guideValues.description.isNullOrEmpty())
          mlkitGuideBuilder.addMember("description = %S", guideValues.description)
        if (guideValues.minimum != null)
          mlkitGuideBuilder.addMember("minimum = %L", guideValues.minimum)
        if (guideValues.maximum != null)
          mlkitGuideBuilder.addMember("maximum = %L", guideValues.maximum)
        if (guideValues.minItems != null)
          mlkitGuideBuilder.addMember("minItems = %L", guideValues.minItems)
        if (guideValues.maxItems != null)
          mlkitGuideBuilder.addMember("maxItems = %L", guideValues.maxItems)
        if (!guideValues.format.isNullOrEmpty())
          mlkitGuideBuilder.addMember("format = %S", guideValues.format)
        if (!guideValues.enumValues.isNullOrEmpty()) {
          val enumElements = guideValues.enumValues.joinToString { "%S" }
          mlkitGuideBuilder.addMember(
            "enumValues = arrayOf($enumElements)",
            *guideValues.enumValues.toTypedArray(),
          )
        }
        paramBuilder.addAnnotation(mlkitGuideBuilder.build())
      }

      primaryConstructor.addParameter(paramBuilder.build())
      classBuilder.addProperty(propBuilder.build())

      if (isListOfGenerableClass(propType)) {
        val qualifiedName = propType.declaration.qualifiedName?.asString()
        if (qualifiedName == "kotlin.collections.MutableList") {
          toSdkArgs.add("$propName = this.$propName.map { it.toSdk() }.toMutableList()")
        } else if (
          qualifiedName == "java.util.ArrayList" || qualifiedName == "kotlin.collections.ArrayList"
        ) {
          toSdkArgs.add("$propName = ArrayList(this.$propName.map { it.toSdk() })")
        } else {
          toSdkArgs.add("$propName = this.$propName.map { it.toSdk() }")
        }
      } else if (isGenerableClass(propType)) {
        toSdkArgs.add("$propName = this.$propName.toSdk()")
      } else {
        toSdkArgs.add("$propName = this.$propName")
      }
    }

    classBuilder.primaryConstructor(primaryConstructor.build())
    toSdkBuilder.addStatement(
      "return %T(\n  ${toSdkArgs.joinToString(",\n  ")}\n)",
      classDeclaration.toClassName(),
    )
    classBuilder.addFunction(toSdkBuilder.build())

    fileBuilder.addType(classBuilder.build())
    return fileBuilder.build()
  }

  private fun isListOfBasicType(type: KSType): Boolean {
    val qualifiedName = type.declaration.qualifiedName?.asString()
    return qualifiedName in
      listOf(
        "kotlin.collections.List",
        "java.util.List",
        "kotlin.collections.MutableList",
        "java.util.ArrayList",
      )
  }

  fun generateMlKitProviderFileSpec(classDeclaration: KSClassDeclaration): FileSpec {
    val packageName = classDeclaration.packageName.asString()
    val companionClassName = classDeclaration.getMlKitCompanionClassName()
    val providerClassName = "${companionClassName}Provider"
    val companionClass = ClassName(packageName, companionClassName)

    val fileBuilder =
      FileSpec.builder(packageName, providerClassName).addAnnotation(Generated::class)

    val classBuilder =
      TypeSpec.classBuilder(providerClassName)
        .addSuperinterface(ClassName("com.google.mlkit.genai.schema.guided", "GenerableProvider"))
    val keepAnnotation = AnnotationSpec.builder(ClassName("androidx.annotation", "Keep")).build()
    classBuilder.addAnnotation(keepAnnotation)

    val targetClassProp =
      PropertySpec.builder(
          "targetClass",
          ClassName("kotlin.reflect", "KClass")
            .parameterizedBy(com.squareup.kotlinpoet.WildcardTypeName.producerOf(Any::class)),
        )
        .addModifiers(KModifier.OVERRIDE)
        .getter(FunSpec.getterBuilder().addStatement("return %T::class", companionClass).build())
        .build()
    classBuilder.addProperty(targetClassProp)

    val generableAnn =
      classDeclaration.annotations.firstOrNull { it.shortName.getShortName() == "Generable" }
    val classDesc = getStringFromAnnotation(generableAnn, "description") ?: ""

    val getGenerableDetailFun =
      FunSpec.builder("getGenerableDetail")
        .addModifiers(KModifier.OVERRIDE)
        .returns(
          ClassName("com.google.mlkit.genai.schema.guided", "GenerableDetail")
            .parameterizedBy(com.squareup.kotlinpoet.WildcardTypeName.producerOf(Any::class))
        )

    val guideDetailListCode = CodeBlock.builder()
    guideDetailListCode.addStatement("val guideDetails = listOf(")
    guideDetailListCode.indent()

    classDeclaration.getAllProperties().forEach { property ->
      val propName = property.simpleName.asString()
      val propType = property.type.resolve()
      val isList = isListOfGenerableClass(propType) || isListOfBasicType(propType)
      val nullable = propType.isMarkedNullable

      val typeClass: TypeName =
        if (isList) {
          ClassName("kotlin.collections", "List")
        } else if (isGenerableClass(propType)) {
          val ksClass = propType.declaration as KSClassDeclaration
          ClassName(ksClass.packageName.asString(), ksClass.getMlKitCompanionClassName())
        } else {
          propType.toClassName().copy(nullable = false)
        }

      val listItemTypeClass: TypeName? =
        if (isList) {
          val argType = propType.arguments.firstOrNull()?.type?.resolve()
          if (argType != null) {
            if (isGenerableClass(argType)) {
              val ksClass = argType.declaration as KSClassDeclaration
              ClassName(ksClass.packageName.asString(), ksClass.getMlKitCompanionClassName())
            } else {
              argType.toClassName().copy(nullable = false)
            }
          } else null
        } else null

      val guideAnn = property.annotations.firstOrNull { it.shortName.getShortName() == "Guide" }
      val guideValues =
        if (guideAnn != null) {
          getGuideValuesFromAnnotation(guideAnn, getStringFromAnnotation(guideAnn, "description"))
        } else {
          GuideValues(null, null, null, null, null, null)
        }

      val enumValuesCode =
        if (!guideValues.enumValues.isNullOrEmpty()) {
          val elements = guideValues.enumValues.joinToString { "%S" }
          CodeBlock.of("arrayOf($elements)", *guideValues.enumValues.toTypedArray())
        } else {
          CodeBlock.of("null")
        }

      guideDetailListCode.addStatement(
        "%T(\n" +
          "  name = %S,\n" +
          "  type = %T::class,\n" +
          "  nullable = %L,\n" +
          "  description = %L,\n" +
          "  maxItems = %L,\n" +
          "  minItems = %L,\n" +
          "  maximum = %L,\n" +
          "  minimum = %L,\n" +
          "  enumValues = %L,\n" +
          "  isList = %L,\n" +
          "  listItemType = %L\n" +
          "),",
        ClassName("com.google.mlkit.genai.schema.guided", "GenerableDetail", "GuideDetail"),
        propName,
        typeClass,
        nullable,
        if (guideValues.description != null) CodeBlock.of("%S", guideValues.description)
        else CodeBlock.of("null"),
        if (guideValues.maxItems != null) guideValues.maxItems else "null",
        if (guideValues.minItems != null) guideValues.minItems else "null",
        if (guideValues.maximum != null) guideValues.maximum else "null",
        if (guideValues.minimum != null) guideValues.minimum else "null",
        enumValuesCode,
        isList,
        if (listItemTypeClass != null) CodeBlock.of("%T::class", listItemTypeClass)
        else CodeBlock.of("null"),
      )
    }

    guideDetailListCode.unindent()
    guideDetailListCode.addStatement(")")
    guideDetailListCode.addStatement(
      "return %T(\n  description = %S,\n  guideDetails = guideDetails\n)",
      ClassName("com.google.mlkit.genai.schema.guided", "GenerableDetail"),
      classDesc,
    )

    getGenerableDetailFun.addCode(guideDetailListCode.build())
    classBuilder.addFunction(getGenerableDetailFun.build())

    fileBuilder.addType(classBuilder.build())
    return fileBuilder.build()
  }
}
