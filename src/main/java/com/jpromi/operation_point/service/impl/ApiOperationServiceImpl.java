package com.jpromi.operation_point.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jpromi.operation_point.enums.ServiceOriginEnum;
import com.jpromi.operation_point.entity.*;
import com.jpromi.operation_point.model.*;
import com.jpromi.operation_point.repository.FiredepartmentRepository;
import com.jpromi.operation_point.repository.OperationRepository;
import com.jpromi.operation_point.repository.UnitRepository;
import com.jpromi.operation_point.service.ApiOperationService;
import com.jpromi.operation_point.service.LocationService;
import com.jpromi.operation_point.service.OperationVariableService;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.util.DigestUtils;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import java.io.IOException;
import java.io.InputStream;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ApiOperationServiceImpl implements ApiOperationService {
    private final OperationVariableService operationVariableService;
    private final OperationRepository operationRepository;
    private final FiredepartmentRepository firedepartmentRepository;
    private final UnitRepository unitRepository;
    private final LocationService locationService;

    private static Map<String, String> alarmTextCacheBl;
    private static Map<String, String> districtCacheBl;
    private static Map<String, String> districtCacheSt;

    @Value("${com.jpromi.operation_point.crawler.tyrol.token}")
    private String crawlerTyrolAuthentication;

    @Autowired
    public ApiOperationServiceImpl(OperationVariableService operationVariableService, OperationRepository operationRepository, FiredepartmentRepository firedepartmentRepository, UnitRepository unitRepository, LocationService locationService) {
        this.operationVariableService = operationVariableService;
        this.operationRepository = operationRepository;
        this.firedepartmentRepository = firedepartmentRepository;
        this.unitRepository = unitRepository;
        this.locationService = locationService;
    }

    @Override
    public void getOperationListBurgenland() {
        try {
            // get data from API
            ApiOperationBurgenlandResponse result = fetchClient(
                    "https://www.lsz-b.at/fuer-einsatzorganisationen/feuerwehr-einsatzkarte/?tx_lszoperations_operations[action]=bgldData&tx_lszoperations_operations[controller]=Operations",
                    ApiOperationBurgenlandResponse.class,
                    MediaType.APPLICATION_JSON
            );

            // build operation
            List<Operation> operationList = new ArrayList<>();

            result.getOperations().forEach( operation -> {
                Operation _operation = updateSavedOperationBurgenland(operation);
                if (_operation != null) {
                    operationList.add(_operation);
                }
            });

            checkVanishedOperations(operationList, ServiceOriginEnum.BL_LSZ_PUB);

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Burgenland API", e);
        }
    }

    @Override
    public void getOperationListLowerAustria() {
        try {
            // get data from API
            ApiOperationLowerAustriaListResponse result = fetchClient(
                    "https://infoscreen.florian10.info/OWS/wastlMobile/getEinsatzAktiv.ashx",
                    ApiOperationLowerAustriaListResponse.class,
                    MediaType.APPLICATION_JSON
            );

            // build operation
            List<Operation> operationList = new ArrayList<>();

            result.getEinsatz().forEach( operationListEntry -> {
                try {
                    ApiOperationLowerAustriaResponse operation = getOperationByWastlPubIdLowerAustria(operationListEntry.getI());
                    Operation _operation = updateSavedOperationLowerAustria(operation, operationListEntry.getI(), operationListEntry.getB());
                    if (_operation != null) {
                        operationList.add(_operation);
                    }

                } catch (Exception e) {
                    System.err.println("Error processing operation: " + operationListEntry.getI() + " - " + e.getMessage());
                }
            });

            checkVanishedOperations(operationList, ServiceOriginEnum.LA_WASTL_PUB);

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Lower Austria API", e);
        }
    }

    @Override
    public void getOperationListUpperAustria() {
        try {
            // get data from API
            ApiOperationUpperAustriaXmlResponse result = fetchClient(
                    "https://cf-einsaetze.ooelfv.at/webext2/rss/webext2_laufend.xml",
                    ApiOperationUpperAustriaXmlResponse.class,
                    MediaType.APPLICATION_XML
            );

            System.out.println(result);

            // build operation
            List<Operation> operationList = new ArrayList<>();

            for (ApiOperationUpperAustriaXmlResponse.EinsatzList.Einsatz operation : result.getEinsaetze().getEinsatz()) {
                operationList.add(updateSavedOperationUpperAustria(operation, result.getResources().getResource()));
            }

            // TODO: Uncomment when XML parsing is implemented
            checkVanishedOperations(operationList, ServiceOriginEnum.UA_LFV_PUB);

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Upper Austria API", e);
        }
    }


    @Override
    public void getOperationListStyria() {
        try {
            // fix ssl issue
            SslContext sslContext = SslContextBuilder
                    .forClient()
                    .trustManager(InsecureTrustManagerFactory.INSTANCE)
                    .build();

            HttpClient httpClient = HttpClient.create().secure(t -> t.sslContext(sslContext));

            WebClient webClient = WebClient.builder()
                    .clientConnector(new ReactorClientHttpConnector(httpClient))
                    .build();

            // get data from API
            String json = fetchClient("https://einsatzkarte.lfvstmk.at/data/public_current.json",
                    String.class,
                    MediaType.APPLICATION_JSON
            );

            // Remove weird first char
            if (json != null && json.startsWith("\uFEFF")) {
                json = json.substring(1);
            }

            ObjectMapper objectMapper = new ObjectMapper();
            ApiOperationStyriaResponse result = objectMapper.readValue(json, ApiOperationStyriaResponse.class);

            // build operation
            List<Operation> operationList = new ArrayList<>();

            result.getFeatures().forEach( operation -> {
                Operation _operation = updateSavedOperationStyria(operation);
                if (_operation != null) {
                    operationList.add(_operation);
                }
            });

            checkVanishedOperations(operationList, ServiceOriginEnum.ST_LFV_PUB);

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Styria API", e);
        }
    }

    @Override
    public void getOperationListTyrol() {
        try {
            // get data from API
            WebClient webClient = WebClient.create();
            ApiOperationTyrolResponse data = fetchClient(
                    "https://fastapi.feuerwehr.tirol/extAlarmsTirol/" + crawlerTyrolAuthentication + "/data",
                    ApiOperationTyrolResponse.class,
                    MediaType.APPLICATION_JSON
            );

            // build operation
            List<Operation> operationList = new ArrayList<>();

            data.getData().forEach( operation -> {
                Operation _operation = updateSavedOperationTyrol(operation);
                if (_operation != null) {
                    operationList.add(_operation);
                }
            });

            checkVanishedOperations(operationList, ServiceOriginEnum.TYROL_LFS_APP);

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Tyrol API", e);
        }
    }

    @Override
    public void getOperationListCarinthia() {
        try {
            // get data from API
            String result = fetchClient(
                    "https://alarmierungen.feuerwehr-ktn.at/",
                    String.class,
                    MediaType.TEXT_PLAIN
            );

            Pattern pattern = Pattern.compile("\\bvar\\s+cfg\\s*=\\s*[\"']([^\"']+)[\"']");
            Matcher matcher = pattern.matcher(result);

            if (matcher.find()) {
                String base64 = matcher.group(1);

                // decode String
                byte[] decodedBytes = Base64.getDecoder().decode(base64);
                String decodedString = new String(decodedBytes);


                // map String to Object
                try {
                    ObjectMapper mapper = new ObjectMapper();
                    mapper.configure(
                            DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                            false
                    );

                    ApiOperationCarinthiaResponse data = mapper.readValue(
                            decodedString,
                            ApiOperationCarinthiaResponse.class
                    );

                    // order List
                    List<ApiOperationCarinthiaResponse.Alert> orderedOperations = getOrderedCarinthiaOperations(data);
                    List<Operation> operations = new ArrayList<>();

                    for (ApiOperationCarinthiaResponse.Alert alert : orderedOperations) {
                        operations.add(updateSavedOperationCarinthia(alert));
                    }

                    checkVanishedOperations(operations, ServiceOriginEnum.CA_LFV_PUB);
                } catch (Exception e) {
                    throw new RuntimeException("Error while parsing Carinthia API Data: ", e);
                }


            } else {
                throw new RuntimeException("Error getting data from Carinthia API");
            }

        } catch (Exception e) {
            throw new RuntimeException("Error fetching operations from Carinthia API", e);
        }
    }

    private Operation updateSavedOperationBurgenland(ApiOperationBurgenlandResponse.ApiOperationBurgenlandResponseOperation response) {
        if (response.getInfo() == null || !response.getInfo()) {
            Optional<Operation> _operation = operationRepository.findByBlId(response.getId().toString());

            if(response.getCode().equals("INFO")) {
                return null;
            }

            if (_operation.isPresent()) {
                Operation operation = _operation.get();
                operation.setAlarmLevel(operationVariableService.getAlarmLevel(response.getCode()));
                operation.setAlarmType(operationVariableService.getAlarmType(response.getCode()));
                operation.setAlarmLevelAddition(operationVariableService.getAlarmLevelAddition(response.getCode()));
                operation.setAlarmText(getAlarmTextBurgenland(response.getCode()));
                operation.setDistrict(getDistrictBurgenland(response.getDistrict()));

                // units
                Long unitCount = response.getNumVehicles();
                // only add units if they are not already present
                List<OperationUnit> operationUnits = operation.getUnits();
                if (operationUnits == null) {
                    operationUnits = new ArrayList<>();
                }
                for (int i = operationUnits.size(); i < unitCount; i++) {
                    OperationUnit unit = OperationUnit.builder()
                            .operation(operation)
                            .build();
                    operationUnits.add(unit);
                }
                operation.setUnits(operationUnits);

                // firedepartments
                List<OperationFiredepartment> firedepartments = List.of();
                if (firedepartments == null) {
                    firedepartments = new ArrayList<>();
                } else {
                    firedepartments = operation.getFiredepartments();
                }

                List<OperationFiredepartment> finalFiredepartments = firedepartments;
                response.getFireServices().forEach(fwName -> {
                    Firedepartment firedepartment = createFiredepartmentIfNotExists(
                            Firedepartment.builder()
                                    .name(fwName)
                                    .friendlyName(fwName)
                                    .addressFederalState("Burgenland")
                                    .build()
                    );

                    // check if firedepartment already exists
                    boolean exists = finalFiredepartments.stream()
                            .anyMatch(opFd -> opFd.getFiredepartment().getName().equals(firedepartment.getName()));
                    if (!exists) {
                        OperationFiredepartment opFd = OperationFiredepartment.builder()
                                .firedepartment(firedepartment)
                                .operation(operation)
                                .build();
                        finalFiredepartments.add(opFd);
                    }
                });
                operation.setFiredepartments(finalFiredepartments);

                // end operation
                if (response.getEndTime() > 0) {
                    long operationEnd = response.getEndTime();
                    operation.setEndTime(Instant.ofEpochSecond(operationEnd).atOffset(OffsetDateTime.now().getOffset()));
                }

                operation.setUpdatedAt(OffsetDateTime.now());

                return operationRepository.save(operation);
            } else {
                long operationStart = response.getStartTime();

                Operation operation = Operation.builder()
                        .blId(response.getId().toString())
                        .alarmLevel(operationVariableService.getAlarmLevel(response.getCode()))
                        .alarmType(operationVariableService.getAlarmType(response.getCode()))
                        .alarmLevelAddition(operationVariableService.getAlarmLevelAddition(response.getCode()))
                        .alarmText(getAlarmTextBurgenland(response.getCode()))
                        .startTime(Instant.ofEpochSecond(operationStart).atOffset(OffsetDateTime.now().getOffset()))
                        .location(response.getPlaceOfOperation())
                        .district(getDistrictBurgenland(response.getDistrict()))
                        .federalState("Burgenland")
                        .serviceOrigin(ServiceOriginEnum.BL_LSZ_PUB)
                        .build();

                // firedepartments
                List<OperationFiredepartment> firedepartments = new ArrayList<>();
                response.getFireServices().forEach(fwName -> {
                    Firedepartment firedepartment = createFiredepartmentIfNotExists(
                            Firedepartment.builder()
                                    .name(fwName)
                                    .friendlyName(fwName)
                                    .addressFederalState("Burgenland")
                                    .build()
                    );

                    OperationFiredepartment opFd = OperationFiredepartment.builder()
                            .firedepartment(firedepartment)
                            .operation(operation)
                            .build();

                    firedepartments.add(opFd);
                });
                operation.setFiredepartments(firedepartments);

                // units
                Long unitCount = response.getNumVehicles();
                List<OperationUnit> operationUnits = new ArrayList<>();
                for (int i = 0; i < unitCount; i++) {
                    OperationUnit unit = OperationUnit.builder()
                            .operation(operation)
                            .build();
                    operationUnits.add(unit);
                }
                operation.setUnits(operationUnits);

                // end operation
                if (response.getEndTime() > 0) {
                    long operationEnd = response.getEndTime();
                    operation.setEndTime(Instant.ofEpochSecond(operationEnd).atOffset(OffsetDateTime.now().getOffset()));
                }

                return operationRepository.save(operation);
            }
        }

        return null;
    }

    private Operation updateSavedOperationUpperAustria(ApiOperationUpperAustriaXmlResponse.EinsatzList.Einsatz response, List<ApiOperationUpperAustriaXmlResponse.ResourcesList.Resource> resources) {
        Optional<Operation> _operation = operationRepository.findByUaId(response.getNum1());

        String alarmSplit = response.getEinsatztyp().getId().split("-")[0];

        if(_operation.isPresent()) {
            Operation operation = _operation.get();
            operation.setUaAlarmTypeType(response.getEinsatztyp().getId());
            operation.setUaAlarmTypeId(response.getEinsatztyp().getId());
            operation.setAlarmType(operationVariableService.getAlarmType(alarmSplit));
            operation.setAlarmLevel(operationVariableService.getAlarmLevel(alarmSplit));
            operation.setAlarmText(response.getEinsatztyp().getValue());
            operation.setLocation(response.getAdresse().getEarea());
            operation.setCity(response.getAdresse().getEarea());
            operation.setDistrict(response.getBezirk().getValue());


            operation.setUpdatedAt(OffsetDateTime.now());

            // firedepartments
            List<OperationFiredepartment> firedepartments = operation.getFiredepartments();
            List<OperationFiredepartment> finalFiredepartments = firedepartments;
            for (ApiOperationUpperAustriaXmlResponse.IdValueType firedepartment : response.getEinheiten().getEinheit()) {
                // replace Feuerwehr/Florian to FW
                String cleanedName = firedepartment.getValue();
                if (cleanedName.startsWith("Feuerwehr/Florian ")) {
                    cleanedName = "FW " + cleanedName.substring(18);
                }

                Firedepartment _firedepartment = createFiredepartmentIfNotExists(
                        Firedepartment.builder()
                                .name(firedepartment.getValue())
                                .friendlyName(cleanedName)
                                .atFireDepartmentId(getFiredepartmentIdUpperAustria(firedepartment.getValue()))
                                .addressFederalState("Upper Austria")
                                .build()
                );

                // check if firedepartment already exists
                Optional<OperationFiredepartment> existingOpFdOpt = finalFiredepartments.stream()
                        .filter(opFd -> opFd.getFiredepartment().getName().equals(firedepartment.getValue()))
                        .findFirst();

                if (existingOpFdOpt.isEmpty()) {
                    OperationFiredepartment opFd = addExtendedFiredepartmentInfoUpperAustria(
                            OperationFiredepartment.builder()
                                .firedepartment(_firedepartment)
                                .operation(operation)
                                .build(),
                            firedepartment.getId(),
                            resources
                    );
                    firedepartments.add(opFd);
                } else {
                    // update existing
                    OperationFiredepartment existingOpFd = existingOpFdOpt.get();

                    existingOpFd.setFiredepartment(_firedepartment);
                    addExtendedFiredepartmentInfoUpperAustria(existingOpFd, firedepartment.getId(), resources);
                }
            }
            operation.setFiredepartments(firedepartments);

            return operationRepository.save(operation);
        } else {
            Operation operation = Operation.builder()
                    .uaId(response.getNum1())
                    .uaAlarmTypeType(response.getEinsatztyp().getId())
                    .uaAlarmTypeId(response.getEinsatztyp().getId())
                    .alarmType(operationVariableService.getAlarmType(alarmSplit))
                    .alarmLevel(operationVariableService.getAlarmLevel(alarmSplit))
                    .alarmText(response.getEinsatztyp().getValue())
                    .location(response.getAdresse().getEarea())
                    .city(response.getAdresse().getEarea())
                    .district(response.getBezirk().getValue())
                    .federalState("Upper Austria")
                    .serviceOrigin(ServiceOriginEnum.UA_LFV_PUB)
                    .startTime(OffsetDateTime.parse(response.getStartzeit(), DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH)))
                    .build();

            // firedepartments
            List<OperationFiredepartment> firedepartments = new ArrayList<>();
            for (ApiOperationUpperAustriaXmlResponse.IdValueType firedepartment : response.getEinheiten().getEinheit()) {
                // replace Feuerwehr/Florian to FW
                String cleanedName = firedepartment.getValue();
                if (cleanedName.startsWith("Feuerwehr/Florian ")) {
                    cleanedName = "FW " + cleanedName.substring(18);
                }

                Firedepartment _firedepartment = createFiredepartmentIfNotExists(
                        Firedepartment.builder()
                                .name(firedepartment.getValue())
                                .friendlyName(cleanedName)
                                .atFireDepartmentId(getFiredepartmentIdUpperAustria(firedepartment.getValue()))
                                .addressFederalState("Upper Austria")
                                .build()
                );

                OperationFiredepartment opFd = OperationFiredepartment.builder()
                        .firedepartment(_firedepartment)
                        .operation(operation)
                        .build();
                opFd = addExtendedFiredepartmentInfoUpperAustria(opFd, firedepartment.getId(), resources);
                firedepartments.add(opFd);
            }

            operation.setFiredepartments(firedepartments);

            return operationRepository.save(operation);
        }
    }

    private Operation updateSavedOperationStyria(ApiOperationStyriaResponse.ApiOperationStyriaResponseFeature response) {
        Optional<Operation> _opertaion = operationRepository.findByStHash(getStyriaOperationHash(response));

        if(_opertaion.isPresent()) {
            String alarmSplit = response.getProperties().getTyp().split("-")[0];
            Operation operation = _opertaion.get();
            operation.setAlarmType(operationVariableService.getAlarmType(alarmSplit));
            operation.setAlarmLevel(operationVariableService.getAlarmLevel(alarmSplit));
            operation.setAlarmLevelAddition(operationVariableService.getAlarmLevelAddition(alarmSplit));
            operation.setAlarmText(getAlarmTextStyria(response));
            operation.setLat(response.getGeometry().getCoordinates().get(1));
            operation.setLng(response.getGeometry().getCoordinates().get(0));
            operation.setDistrict(getDistrictStyria(response.getProperties().getBereich()));
            operation.setLastSeen(null);

            // main firedepartment
            Firedepartment mainFiredepartment = createFiredepartmentIfNotExists(
                    Firedepartment.builder()
                            .name(response.getProperties().getFeuerwehr())
                            .friendlyName("FW " + response.getProperties().getFeuerwehr())
                            .addressFederalState("Styria")
                            .build()
            );
            List<OperationFiredepartment> firedepartments = operation.getFiredepartments();
            if (firedepartments == null) {
                firedepartments = new ArrayList<>();
            }
            // check if firedepartment already exists
            boolean exists = firedepartments.stream()
                    .anyMatch(opFd -> opFd.getFiredepartment().getName().equals(mainFiredepartment.getName()));
            if (!exists) {
                OperationFiredepartment mainOpFd = OperationFiredepartment.builder()
                        .firedepartment(mainFiredepartment)
                        .operation(operation)
                        .build();
                firedepartments.add(mainOpFd);
            }

            operation.setFiredepartments(firedepartments);

            operation.setUpdatedAt(OffsetDateTime.now());

            // end operation
            if ("Abgeschlossen".equals(response.getProperties().getWehrenImEinsatz())) {
                if (operation.getEndTime() == null) {
                    operation.setEndTime(OffsetDateTime.now());
                }
            } else {
                operation.setEndTime(null);
            }

            return operationRepository.save(operation);
        } else {
            String alarmSplit = response.getProperties().getTyp().split("-")[0];
            Operation operation = Operation.builder()
                    .stInstanceId(response.getProperties().getInstanznummer())
                    .stHash(getStyriaOperationHash(response))
                    .alarmType(operationVariableService.getAlarmType(alarmSplit))
                    .alarmLevel(operationVariableService.getAlarmLevel(alarmSplit))
                    .alarmText(getAlarmTextStyria(response))
                    .startTime(OffsetDateTime.now())
                    .lat(response.getGeometry().getCoordinates().get(1))
                    .lng(response.getGeometry().getCoordinates().get(0))
                    .district(getDistrictStyria(response.getProperties().getBereich()))
                    .serviceOrigin(ServiceOriginEnum.ST_LFV_PUB)
                    .federalState("Styria")
                    .build();

            // firedepartments
            List<OperationFiredepartment> firedepartments = new ArrayList<>();

            // add primary
            Firedepartment mainFiredepartment = createFiredepartmentIfNotExists(
                    Firedepartment.builder()
                            .name(response.getProperties().getFeuerwehr())
                            .friendlyName("FW " + response.getProperties().getFeuerwehr())
                            .addressFederalState("Styria")
                            .build()
            );

            OperationFiredepartment mainOpFd = OperationFiredepartment.builder()
                    .firedepartment(mainFiredepartment)
                    .operation(operation)
                    .build();
            firedepartments.add(mainOpFd);

            operation.setFiredepartments(firedepartments);

            // end operation
            if (response.getProperties().getWehrenImEinsatz().equals("Abgeschlossen") && operation.getEndTime() != null) {
                operation.setEndTime(OffsetDateTime.now());
            } else {
                operation.setEndTime(null);
            }

            return operationRepository.save(operation);
        }
    }

    private Operation updateSavedOperationTyrol(ApiOperationTyrolResponse.Operation response) {
        Optional<Operation> _operation = operationRepository.findByTyEventId(response.getId());

        if(_operation.isPresent()) {
            Operation operation = _operation.get();
            operation.setAlarmText(response.getInfo());
            operation.setCity(response.getCity());
            operation.setDistrict(locationService.getDistrictByZipCode(response.getZipcode()));
            operation.setZipCode(response.getZipcode());
            operation.setLocation(response.getCity());
            operation.setUpdatedAt(OffsetDateTime.now());
            operation.setTyAlarmCategory(operationVariableService.getAlarmCategoryTyrol(response.getNameEventType()));
            operation.setTyAlarmOrganization(operationVariableService.getAlarmOrganizationTyrol(response.getNameEventType()));
            operation.setTyAlarmOutOrder(operationVariableService.getAlarmOutOrderTyrol(response.getNameEventType()));
            operation.setStartTime(LocalDateTime
                    .parse(
                            response.getAlarmtime(),
                            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                    )
                    .atZone(ZoneId.of("Europe/Vienna"))
                    .toOffsetDateTime());

            // firedepartment
            List<OperationFiredepartment> operationFiredepartments = operation.getFiredepartments();

            String cleanedName = response.getNameAtAlarmTime().substring(0, response.getNameAtAlarmTime().length() - 8).trim();
            Firedepartment firedepartment = createFiredepartmentIfNotExists(
                    Firedepartment.builder().name(response.getNameAtAlarmTime()).friendlyName(cleanedName).addressFederalState("Tyrol").build()
            );

            // check if firedepartment already exists
            boolean exists = operationFiredepartments.stream()
                    .anyMatch(opFd -> opFd.getFiredepartment().getName().equals(firedepartment.getName()));
            if (!exists) {
                OperationFiredepartment opFd = OperationFiredepartment.builder()
                        .firedepartment(firedepartment)
                        .operation(operation)
                        .build();
                operationFiredepartments.add(opFd);
            }

            operation.setFiredepartments(operationFiredepartments);

            // end operation
            if (response.getStatus().equals("finished") && operation.getEndTime() == null) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);
        } else {
            Operation operation = Operation.builder()
                    .tyEventId(response.getId())
                    .alarmText(response.getInfo())
                    .tyAlarmCategory(operationVariableService.getAlarmCategoryTyrol(response.getNameEventType()))
                    .tyAlarmOrganization(operationVariableService.getAlarmOrganizationTyrol(response.getNameEventType()))
                    .tyAlarmOutOrder(operationVariableService.getAlarmOutOrderTyrol(response.getNameEventType()))
                    .city(response.getCity())
                    .zipCode(response.getZipcode())
                    .location(response.getCity())
                    .district(locationService.getDistrictByZipCode(response.getZipcode()))
                    .startTime(LocalDateTime
                            .parse(
                                    response.getAlarmtime(),
                                    DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
                            )
                            .atZone(ZoneId.of("Europe/Vienna"))
                            .toOffsetDateTime())
                    .serviceOrigin(ServiceOriginEnum.TYROL_LFS_APP)
                    .federalState("Tyrol")
                    .build();
            // firedepartments
            List<OperationFiredepartment> firedepartments = new ArrayList<>();

            String cleanedName = response.getNameAtAlarmTime().substring(0, response.getNameAtAlarmTime().length() - 8).trim();
            Firedepartment firedepartment = createFiredepartmentIfNotExists(
                    Firedepartment.builder().name(response.getNameAtAlarmTime()).friendlyName(cleanedName).addressFederalState("Tyrol").build()
            );

            OperationFiredepartment opFd = OperationFiredepartment.builder()
                    .firedepartment(firedepartment)
                    .operation(operation)
                    .build();
            firedepartments.add(opFd);

            operation.setFiredepartments(firedepartments);

            // end operation
            if (response.getStatus().equals("finished") && operation.getEndTime() == null) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);
        }
    }

    private Operation updateSavedOperationLowerAustria(ApiOperationLowerAustriaResponse response, String laWastlPubId, String districtId) {
        Optional<Operation> _operation = operationRepository.findByLaSysId(response.getN());

        if(_operation.isPresent()) {
            Operation operation = _operation.get();
            operation.setAlarmType(operationVariableService.getAlarmType(response.getA()));
            operation.setAlarmLevel(operationVariableService.getAlarmLevel(response.getA()));
            operation.setAlarmText(response.getM());
            operation.setStartTime(operationVariableService.getTimeFromDateAndTime(response.getD(), response.getT()));
            operation.setLocation(response.getO());
            operation.setCity(response.getO());
            if (!response.getP().isEmpty()) {
                operation.setDistrict(locationService.getDistrictByZipCode(response.getP()));
            } else {
                if (!districtId.isEmpty()) {
                    operation.setDistrict(getDistrictLowerAustria(districtId));
                }
            }
            operation.setZipCode(response.getP());
            operation.setLastSeen(null);
            operation.setEndTime(null);

            // firedepartments / units, and check if they already exist
            List<OperationFiredepartment> firedepartments = operation.getFiredepartments();
            List<OperationUnit> units = operation.getUnits();
            if (firedepartments == null) {
                firedepartments = new ArrayList<>();
            } else {
                firedepartments = operation.getFiredepartments();
            }
            if (units == null) {
                units = new ArrayList<>();
            }
            List<OperationUnit> finalUnits = units;
            List<OperationFiredepartment> finalFiredepartments = firedepartments;
            response.getDispo().forEach(dispo -> {
                if(isUnitLowerAustria(dispo.getN())) {
                    // unit
                    Unit unit = createUnitIfNotExists(
                            Unit.builder().name(dispo.getN()).build()
                    );
                    // check if unit already exists
                    boolean exists = finalUnits.stream()
                            .anyMatch(opUn -> opUn.getUnit().getName().equals(unit.getName()));
                    if (!exists) {
                        OperationUnit operationUnit = OperationUnit.builder()
                                .unit(unit)
                                .operation(operation)
                                .dispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()))
                                .alarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()))
                                .outTime(operationVariableService.getFromAnonymousTime(dispo.getOt()))
                                .inTime(operationVariableService.getFromAnonymousTime(dispo.getIt()))
                                .build();
                        finalUnits.add(operationUnit);
                    } else {
                        // update existing unit
                        OperationUnit existingUnit = finalUnits.stream()
                                .filter(opUn -> opUn.getUnit().getName().equals(unit.getName()))
                                .findFirst()
                                .orElse(null);
                        if (existingUnit != null) {
                            existingUnit.setDispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()));
                            existingUnit.setAlarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()));
                            existingUnit.setOutTime(operationVariableService.getFromAnonymousTime(dispo.getOt()));
                            existingUnit.setInTime(operationVariableService.getFromAnonymousTime(dispo.getIt()));
                        }
                    }
                } else {
                    // firedepartment
                    Firedepartment firedepartment = createFiredepartmentIfNotExists(
                            Firedepartment.builder().name(dispo.getN()).addressFederalState("Lower Austria").build()
                    );
                    // check if unit already exists
                    boolean exists = finalFiredepartments.stream()
                            .anyMatch(opUn -> opUn.getFiredepartment().getName().equals(firedepartment.getName()));
                    if (!exists) {
                        OperationFiredepartment operationFiredepartment = OperationFiredepartment.builder()
                                .firedepartment(firedepartment)
                                .operation(operation)
                                .dispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()))
                                .alarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()))
                                .outTime(operationVariableService.getFromAnonymousTime(dispo.getOt()))
                                .inTime(operationVariableService.getFromAnonymousTime(dispo.getIt()))
                                .build();
                        finalFiredepartments.add(operationFiredepartment);
                    } else {
                        // update existing firedepartment
                        OperationFiredepartment existingUnit = finalFiredepartments.stream()
                                .filter(opUn -> opUn.getFiredepartment().getName().equals(firedepartment.getName()))
                                .findFirst()
                                .orElse(null);
                        if (existingUnit != null) {
                            existingUnit.setDispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()));
                            existingUnit.setAlarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()));
                            existingUnit.setOutTime(operationVariableService.getFromAnonymousTime(dispo.getOt()));
                            existingUnit.setInTime(operationVariableService.getFromAnonymousTime(dispo.getIt()));
                        }
                    }
                }
            });

            operation.setFiredepartments(finalFiredepartments);
            operation.setUnits(finalUnits);

            operation.setUpdatedAt(OffsetDateTime.now());

            if (operation.getEndTime() == null && checkIfOperationMayBeEndedLowerAustria(operation)) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);
        } else {
            Operation operation = Operation.builder()
                    .laSysId(response.getN())
                    .laWastlPubId(laWastlPubId)
                    .laId(response.getId())

                    .alarmText(response.getM())
                    .alarmType(operationVariableService.getAlarmType(response.getA()))
                    .alarmLevel(operationVariableService.getAlarmLevel(response.getA()))
                    .startTime(operationVariableService.getTimeFromDateAndTime(response.getD(), response.getT()))
                    .location(response.getO())
                    .city(response.getO())
                    .zipCode(response.getP())
                    .federalState("Lower Austria")
                    .serviceOrigin(ServiceOriginEnum.LA_WASTL_PUB)
                    .build();

            if (!response.getP().isEmpty()) {
                operation.setDistrict(locationService.getDistrictByZipCode(response.getP()));
            } else {
                if (!districtId.isEmpty()) {
                    operation.setDistrict(getDistrictLowerAustria(districtId));
                }
            }

            // firedepartments / units
            List<OperationFiredepartment> firedepartments = new ArrayList<>();
            List<OperationUnit> units = new ArrayList<>();

            response.getDispo().forEach(dispo -> {
                if(isUnitLowerAustria(dispo.getN())) {
                    // unit
                    Unit unit = createUnitIfNotExists(
                            Unit.builder().name(dispo.getN()).build()
                    );
                    OperationUnit operationUnit = OperationUnit.builder()
                            .unit(unit)
                            .operation(operation)
                            .dispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()))
                            .alarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()))
                            .outTime(operationVariableService.getFromAnonymousTime(dispo.getOt()))
                            .inTime(operationVariableService.getFromAnonymousTime(dispo.getIt()))
                            .build();
                    units.add(operationUnit);
                } else {
                    // firedepartment
                    Firedepartment firedepartment = createFiredepartmentIfNotExists(
                            Firedepartment.builder().name(dispo.getN()).addressFederalState("Lower Austria").build()
                    );

                    OperationFiredepartment opFd = OperationFiredepartment.builder()
                            .firedepartment(firedepartment)
                            .operation(operation)
                            .dispoTime(operationVariableService.getFromAnonymousTime(dispo.getDt()))
                            .alarmTime(operationVariableService.getFromAnonymousTime(dispo.getAt()))
                            .outTime(operationVariableService.getFromAnonymousTime(dispo.getOt()))
                            .inTime(operationVariableService.getFromAnonymousTime(dispo.getIt()))
                            .build();
                    firedepartments.add(opFd);
                }
            });
            operation.setFiredepartments(firedepartments);
            operation.setUnits(units);

            if (operation.getEndTime() == null && checkIfOperationMayBeEndedLowerAustria(operation)) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);
        }
    }

    private ApiOperationLowerAustriaResponse getOperationByWastlPubIdLowerAustria(String laWastlPubId) {
        if(laWastlPubId != null) {
            try {
                // get data from API
                return fetchClient(
                        "https://infoscreen.florian10.info/OWS/wastlMobile/geteinsatzdata.ashx?id=" + laWastlPubId,
                        ApiOperationLowerAustriaResponse.class,
                        MediaType.APPLICATION_JSON
                );
            } catch (Exception e) {
                throw new RuntimeException("Error fetching operation by ID from Lower Austria API", e);
            }
        } else {
            throw new IllegalArgumentException("laWastlPubId cannot be null");
        }

    }


    private Firedepartment createFiredepartmentIfNotExists(Firedepartment firedepartment) {
        if (firedepartment.getFriendlyName() == null || firedepartment.getFriendlyName().isEmpty()) {
            firedepartment.setFriendlyName(firedepartment.getName());
        }
        Optional<Firedepartment> existing = firedepartmentRepository.findByName(firedepartment.getName());
        return existing.orElseGet(() -> firedepartmentRepository.save(firedepartment));
    }

    private Unit createUnitIfNotExists(Unit unit) {
        if (unit.getFriendlyName() == null || unit.getFriendlyName().isEmpty()) {
            unit.setFriendlyName(unit.getName());
        }
        Optional<Unit> existing = unitRepository.findByName(unit.getName());
        return existing.orElseGet(() -> unitRepository.save(unit));
    }

    private void checkVanishedOperations(List<Operation> operations, ServiceOriginEnum service) {
        List<Operation> savedOperations = operationRepository.findByServiceOriginAndLastSeenNull(service);
        if (savedOperations != null && !savedOperations.isEmpty()) {
            for (Operation savedOperation : savedOperations) {
                boolean found = operations.stream()
                        .anyMatch(op -> op.getId() != null && op.getId().equals(savedOperation.getId()));
                if (!found) {
                    savedOperation.setLastSeen(OffsetDateTime.now());
                    if(savedOperation.getEndTime() == null) {
                        savedOperation.setEndTime(OffsetDateTime.now());
                    }
                    operationRepository.save(savedOperation);
                }
            }
        }
    }

    private List<String> getFiredepartmentsTyrol(List<String> names) {
        List<String> firedepartments = new ArrayList<>();
        for (String name : names) {
            if (name.endsWith("Florian")) {
                String cleanedName = name.substring(0, name.length() - 8).trim();
                firedepartments.add(name);
            }
        }

        return firedepartments;
    }

    private List<String> getUnitsTyrol(List<String> names) {
        List<String> units = new ArrayList<>();
        for (String name : names) {
            if (!name.startsWith("FF")) {
                units.add(name);
            }
        }

        return units;
    }

    private Boolean isUnitLowerAustria(String name) {
        Optional<Unit> unit = unitRepository.findByName(name);

        // check if exists as unit
        if (unit.isPresent()) {
            return true;
        } else {
            Optional<Firedepartment> firedepartment = firedepartmentRepository.findByName(name);
            // check if exists as firedepartment
            if (firedepartment.isPresent()) {
                return false;
            } else {
                // check with name pattern
                if (name.contains("(") && name.contains(")")) {
                    String unitName = name.substring(name.indexOf("(") + 1, name.indexOf(")")).trim();
                    return !(unitName.equals("FF") || unitName.equals("FW"));
                } else {
                    return false;
                }
            }
        }
    }

    private String getDistrictLowerAustria(String bazId) {
        // load json mapping/LA_WASTL_PUB-districts.json
        ObjectMapper mapper = new ObjectMapper();
        try (InputStream is = getClass().getClassLoader().getResourceAsStream("mapping/LA_WASTL_PUB-districts.json")) {
            if (is == null) {
                throw new IllegalStateException("File not found: mapping/LA_WASTL_PUB-districts.json");
            }

            // get districts
            Map<String, String> districts = mapper.readValue(
                    is,
                    new TypeReference<Map<String, String>>() {}
            );

            // return district by bazId
            return districts.getOrDefault(bazId, null);
        } catch (IOException e) {
            throw new RuntimeException("Error reading LA_WASTL_PUB-districts.json", e);
        }
    }

    private String getDistrictStyria(String districtId) {
        if (districtCacheSt == null) {
            synchronized (this) {
                if (districtCacheSt == null) {
                    ObjectMapper mapper = new ObjectMapper();
                    try (InputStream is = getClass().getClassLoader()
                            .getResourceAsStream("mapping/ST_LFV_PUB-districts.json")) {
                        if (is == null)
                            throw new IllegalStateException("File not found: mapping/ST_LFV_PUB-districts.json");

                        districtCacheSt = mapper.readValue(is, new TypeReference<>() {});
                    } catch (IOException e) {
                        throw new RuntimeException("Error reading ST_LFV_PUB-districts.json", e);
                    }
                }
            }
        }

        return districtCacheSt.getOrDefault(districtId, null);
    }

    private String getDistrictBurgenland(String districtId) {
        if (districtCacheBl == null) {
            synchronized (this) {
                if (districtCacheBl == null) {
                    ObjectMapper mapper = new ObjectMapper();
                    try (InputStream is = getClass().getClassLoader()
                            .getResourceAsStream("mapping/BL_LSZ_PUB-districts.json")) {
                        if (is == null)
                            throw new IllegalStateException("File not found: mapping/BL_LSZ_PUB-districts.json");

                        districtCacheBl = mapper.readValue(is, new TypeReference<>() {});
                    } catch (IOException e) {
                        throw new RuntimeException("Error reading BL_LSZ_PUB-districts.json", e);
                    }
                }
            }
        }

        return districtCacheBl.getOrDefault(districtId, null);
    }

    private String getAlarmTextBurgenland(String operationCode) {
        if (alarmTextCacheBl == null) {
            synchronized (this) {
                if (alarmTextCacheBl == null) {
                    ObjectMapper mapper = new ObjectMapper();
                    try (InputStream is = getClass().getClassLoader()
                            .getResourceAsStream("mapping/BL_LSZ_PUB-alarm_text.json")) {
                        if (is == null)
                            throw new IllegalStateException("File not found: mapping/BL_LSZ_PUB-alarm_text.json");

                        alarmTextCacheBl = mapper.readValue(is, new TypeReference<>() {});
                    } catch (IOException e) {
                        throw new RuntimeException("Error reading BL_LSZ_PUB-alarm_text.json", e);
                    }
                }
            }
        }

        return alarmTextCacheBl.getOrDefault(operationCode, null);
    }

    private String getStyriaOperationHash(ApiOperationStyriaResponse.ApiOperationStyriaResponseFeature response) {
        StringBuilder sb = new StringBuilder();
        sb.append(response.getProperties().getInstanznummer());
        sb.append("-");
        sb.append(response.getProperties().getTyp());
        sb.append("-");
        sb.append(response.getProperties().getArt());
        sb.append("-");
        sb.append(response.getProperties().getFeuerwehr());
        sb.append("-");
        sb.append(response.getProperties().getBereich());
        sb.append("-");
        sb.append(response.getGeometry().getCoordinates().get(0));
        sb.append("-");
        sb.append(response.getGeometry().getCoordinates().get(1));
        sb.append("-");
        sb.append(response.getProperties().getDatum());

        return DigestUtils.md5DigestAsHex(sb.toString().getBytes());
    }

    private String getAlarmTextStyria(ApiOperationStyriaResponse.ApiOperationStyriaResponseFeature response) {
        if(response.getProperties().getTyp().split("-").length > 1) {
            String type = response.getProperties().getTyp().split("-")[0];
            return response.getProperties().getTyp().substring(type.length() + 1).replaceAll("-", " ");
        } else {
            return response.getProperties().getArt();
        }
    }

    private Boolean checkIfOperationMayBeEndedLowerAustria(Operation operation) {
        if (operation.getUnits() == null && operation.getFiredepartments() == null) {
            return false;
        }

        if (operation.getUnits() != null) {
            for (OperationUnit unit : operation.getUnits()) {
                if (unit.getInTime() == null) {
                    return false;
                }
            }
        }

        if (operation.getFiredepartments() != null) {
            for (OperationFiredepartment firedepartment : operation.getFiredepartments()) {
                if (firedepartment.getInTime() == null) {
                    return false;
                }
            }
        }

        return true;
    }

    private OperationFiredepartment addExtendedFiredepartmentInfoUpperAustria(OperationFiredepartment opFd, String opFdUaId, List<ApiOperationUpperAustriaXmlResponse.ResourcesList.Resource> resources) {
        for (ApiOperationUpperAustriaXmlResponse.ResourcesList.Resource resource : resources) {
            if (resource.getId().equals(opFdUaId)) {
                opFd.setOutTime(resource.getUsedat().getStartzeit().isEmpty() ? null : OffsetDateTime.parse(resource.getUsedat().getStartzeit(), DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH)));
                opFd.setInTime(resource.getUsedat().getInzeit().isEmpty() ? null : OffsetDateTime.parse(resource.getUsedat().getInzeit(), DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH)));
                break;
            }
        }
        return opFd;
    }

    private String getFiredepartmentIdUpperAustria(String name) {
        // search for last value in () and use as id
        if (name.contains("(") && name.contains(")")) {
            return name.substring(name.lastIndexOf("(") + 1, name.lastIndexOf(")")).trim();
        } else {
            return null;
        }
    }

    // Carinthia
    private List<ApiOperationCarinthiaResponse.Alert> getOrderedCarinthiaOperations(ApiOperationCarinthiaResponse response) {
        List<ApiOperationCarinthiaResponse.Alert> operations = new ArrayList<>();
        
        // add Operations
        for (List<ApiOperationCarinthiaResponse.Alert> alerts : response.getAlerts().values()) {
            operations.addAll(alerts);
        }

        // return order list
        return operations.stream()
                .sorted(Comparator.comparing(ApiOperationCarinthiaResponse.Alert::getSorting))
                .toList();
    }

    private Operation updateSavedOperationCarinthia(ApiOperationCarinthiaResponse.Alert alert) {
        // ignore none FW operations
        if (!"FW".equals(alert.getOrg())) {
            return null;
        }

        // search for Operation
        Optional<Operation> operationPresent = operationRepository.findByCaId(alert.getId());

        if (operationPresent.isPresent()) {
            // operation present
            Operation operation = operationPresent.get();

            operation.setAlarmType(alert.getType().toLowerCase(Locale.ROOT).contains("brand") ? "B" : "T");

            // Note:
            // - DO NOT UPDATE DATE FROM TIMESTAMP
            // - DO NOT UPDATE DISTRICT
            // - Only update ended, firedepartments,...

            // update Firedeparments
            Optional<OperationFiredepartment> opFdState = operation.getFiredepartments()
                    .stream()
                    .filter(fd -> fd.getFiredepartment().getName().equals(alert.getDepartment()))
                    .findFirst();

            if (opFdState.isPresent()) {
                OperationFiredepartment opFd = opFdState.get();

                if (opFd.getInTime() != null) {
                    opFd.setInTime(OffsetDateTime.now());
                }
            } else {
                Firedepartment firedepartment = createFiredepartmentIfNotExists(
                        Firedepartment.builder()
                                .name(alert.getDepartment())
                                .friendlyName(alert.getDepartment())
                                .addressFederalState("Carinthia")
                                .build()
                );

                operation.getFiredepartments().add(
                        OperationFiredepartment.builder()
                                .dispoTime(
                                    Instant
                                        .ofEpochMilli(alert.getTs())
                                        .atZone(ZoneId.of("Europe/Vienna"))
                                        .toOffsetDateTime()
                                )
                                .operation(operation)
                                .firedepartment(firedepartment)
                                .build()
                );
            }

            // set End time
            if (Boolean.TRUE.equals(alert.getEnded())
                    && operation.getEndTime() == null) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);

        } else {
            // operation needs to be created
            Operation operation = Operation.builder()
                    .caId(alert.getId())
                    .alarmText(alert.getType())
                    .location(alert.getDistrict())
                    .startTime(
                            Instant
                                    .ofEpochMilli(alert.getTs())
                                    .atZone(ZoneId.of("Europe/Vienna"))
                                    .toOffsetDateTime()
                    )
                    .district(alert.getDistrict())
                    .alarmType(alert.getType().toLowerCase(Locale.ROOT).contains("brand") ? "B" : "T")
                    .federalState("Carinthia")
                    .firedepartments(new ArrayList<>())
                    .units(new ArrayList<>())
                    .serviceOrigin(ServiceOriginEnum.CA_LFV_PUB)
                    .build();

            // Add Firedepartment
            Firedepartment firedepartment = createFiredepartmentIfNotExists(
                    Firedepartment.builder()
                            .name(alert.getDepartment())
                            .friendlyName(alert.getDepartment())
                            .addressFederalState("Carinthia")
                            .build()
            );

            operation.getFiredepartments().add(
                    OperationFiredepartment.builder()
                            .dispoTime(
                                    Instant
                                        .ofEpochMilli(alert.getTs())
                                        .atZone(ZoneId.of("Europe/Vienna"))
                                        .toOffsetDateTime()
                            )
                            .operation(operation)
                            .firedepartment(firedepartment)
                            .build()
            );

            // check if Operations is ended
            if (Boolean.TRUE.equals(alert.getEnded())) {
                operation.setEndTime(OffsetDateTime.now());
            }

            return operationRepository.save(operation);

        }
    }

    // API Fetch
    private <T> T fetchClient(String url, Class<T> responseType, MediaType mediaType) {
        return WebClient.create()
                .get()
                .uri(url)
                .retrieve()
                .bodyToMono(responseType)
                .block(Duration.ofSeconds(60));
    }
}
