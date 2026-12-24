package com.circleup.events.rpc;

import static io.grpc.MethodDescriptor.generateFullMethodName;

/**
 * <pre>
 * All calls require x-user-id metadata in the local demo.
 * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
 * </pre>
 */
@io.grpc.stub.annotations.GrpcGenerated
public final class EventsGrpc {

  private EventsGrpc() {}

  public static final java.lang.String SERVICE_NAME = "circleup.events.v1.Events";

  // Static method descriptors that strictly reflect the proto.
  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CreateRequest,
      com.circleup.events.rpc.EventApi.EventView> getCreateEventMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "CreateEvent",
      requestType = com.circleup.events.rpc.EventApi.CreateRequest.class,
      responseType = com.circleup.events.rpc.EventApi.EventView.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CreateRequest,
      com.circleup.events.rpc.EventApi.EventView> getCreateEventMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CreateRequest, com.circleup.events.rpc.EventApi.EventView> getCreateEventMethod;
    if ((getCreateEventMethod = EventsGrpc.getCreateEventMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getCreateEventMethod = EventsGrpc.getCreateEventMethod) == null) {
          EventsGrpc.getCreateEventMethod = getCreateEventMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.CreateRequest, com.circleup.events.rpc.EventApi.EventView>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "CreateEvent"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.CreateRequest.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventView.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("CreateEvent"))
              .build();
        }
      }
    }
    return getCreateEventMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.EventView> getGetEventMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "GetEvent",
      requestType = com.circleup.events.rpc.EventApi.EventRef.class,
      responseType = com.circleup.events.rpc.EventApi.EventView.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.EventView> getGetEventMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.EventView> getGetEventMethod;
    if ((getGetEventMethod = EventsGrpc.getGetEventMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getGetEventMethod = EventsGrpc.getGetEventMethod) == null) {
          EventsGrpc.getGetEventMethod = getGetEventMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.EventView>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "GetEvent"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventRef.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventView.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("GetEvent"))
              .build();
        }
      }
    }
    return getGetEventMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.ListRequest,
      com.circleup.events.rpc.EventApi.EventPage> getListEventsMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "ListEvents",
      requestType = com.circleup.events.rpc.EventApi.ListRequest.class,
      responseType = com.circleup.events.rpc.EventApi.EventPage.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.ListRequest,
      com.circleup.events.rpc.EventApi.EventPage> getListEventsMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.ListRequest, com.circleup.events.rpc.EventApi.EventPage> getListEventsMethod;
    if ((getListEventsMethod = EventsGrpc.getListEventsMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getListEventsMethod = EventsGrpc.getListEventsMethod) == null) {
          EventsGrpc.getListEventsMethod = getListEventsMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.ListRequest, com.circleup.events.rpc.EventApi.EventPage>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "ListEvents"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.ListRequest.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventPage.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("ListEvents"))
              .build();
        }
      }
    }
    return getListEventsMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.UpdateRequest,
      com.circleup.events.rpc.EventApi.EventView> getUpdateEventMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "UpdateEvent",
      requestType = com.circleup.events.rpc.EventApi.UpdateRequest.class,
      responseType = com.circleup.events.rpc.EventApi.EventView.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.UpdateRequest,
      com.circleup.events.rpc.EventApi.EventView> getUpdateEventMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.UpdateRequest, com.circleup.events.rpc.EventApi.EventView> getUpdateEventMethod;
    if ((getUpdateEventMethod = EventsGrpc.getUpdateEventMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getUpdateEventMethod = EventsGrpc.getUpdateEventMethod) == null) {
          EventsGrpc.getUpdateEventMethod = getUpdateEventMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.UpdateRequest, com.circleup.events.rpc.EventApi.EventView>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "UpdateEvent"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.UpdateRequest.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventView.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("UpdateEvent"))
              .build();
        }
      }
    }
    return getUpdateEventMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CancelRequest,
      com.circleup.events.rpc.EventApi.EventView> getCancelEventMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "CancelEvent",
      requestType = com.circleup.events.rpc.EventApi.CancelRequest.class,
      responseType = com.circleup.events.rpc.EventApi.EventView.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CancelRequest,
      com.circleup.events.rpc.EventApi.EventView> getCancelEventMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.CancelRequest, com.circleup.events.rpc.EventApi.EventView> getCancelEventMethod;
    if ((getCancelEventMethod = EventsGrpc.getCancelEventMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getCancelEventMethod = EventsGrpc.getCancelEventMethod) == null) {
          EventsGrpc.getCancelEventMethod = getCancelEventMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.CancelRequest, com.circleup.events.rpc.EventApi.EventView>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "CancelEvent"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.CancelRequest.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventView.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("CancelEvent"))
              .build();
        }
      }
    }
    return getCancelEventMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.RsvpRequest,
      com.circleup.events.rpc.EventApi.EventView> getRespondMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "Respond",
      requestType = com.circleup.events.rpc.EventApi.RsvpRequest.class,
      responseType = com.circleup.events.rpc.EventApi.EventView.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.RsvpRequest,
      com.circleup.events.rpc.EventApi.EventView> getRespondMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.RsvpRequest, com.circleup.events.rpc.EventApi.EventView> getRespondMethod;
    if ((getRespondMethod = EventsGrpc.getRespondMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getRespondMethod = EventsGrpc.getRespondMethod) == null) {
          EventsGrpc.getRespondMethod = getRespondMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.RsvpRequest, com.circleup.events.rpc.EventApi.EventView>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "Respond"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.RsvpRequest.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventView.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("Respond"))
              .build();
        }
      }
    }
    return getRespondMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.Roster> getListParticipantsMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "ListParticipants",
      requestType = com.circleup.events.rpc.EventApi.EventRef.class,
      responseType = com.circleup.events.rpc.EventApi.Roster.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.Roster> getListParticipantsMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.Roster> getListParticipantsMethod;
    if ((getListParticipantsMethod = EventsGrpc.getListParticipantsMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getListParticipantsMethod = EventsGrpc.getListParticipantsMethod) == null) {
          EventsGrpc.getListParticipantsMethod = getListParticipantsMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.Roster>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "ListParticipants"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventRef.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.Roster.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("ListParticipants"))
              .build();
        }
      }
    }
    return getListParticipantsMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.History> getGetHistoryMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "GetHistory",
      requestType = com.circleup.events.rpc.EventApi.EventRef.class,
      responseType = com.circleup.events.rpc.EventApi.History.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.History> getGetHistoryMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.History> getGetHistoryMethod;
    if ((getGetHistoryMethod = EventsGrpc.getGetHistoryMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getGetHistoryMethod = EventsGrpc.getGetHistoryMethod) == null) {
          EventsGrpc.getGetHistoryMethod = getGetHistoryMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.History>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "GetHistory"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventRef.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.History.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("GetHistory"))
              .build();
        }
      }
    }
    return getGetHistoryMethod;
  }

  private static volatile io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.Schedule> getGetRemindersMethod;

  @io.grpc.stub.annotations.RpcMethod(
      fullMethodName = SERVICE_NAME + '/' + "GetReminders",
      requestType = com.circleup.events.rpc.EventApi.EventRef.class,
      responseType = com.circleup.events.rpc.EventApi.Schedule.class,
      methodType = io.grpc.MethodDescriptor.MethodType.UNARY)
  public static io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef,
      com.circleup.events.rpc.EventApi.Schedule> getGetRemindersMethod() {
    io.grpc.MethodDescriptor<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.Schedule> getGetRemindersMethod;
    if ((getGetRemindersMethod = EventsGrpc.getGetRemindersMethod) == null) {
      synchronized (EventsGrpc.class) {
        if ((getGetRemindersMethod = EventsGrpc.getGetRemindersMethod) == null) {
          EventsGrpc.getGetRemindersMethod = getGetRemindersMethod =
              io.grpc.MethodDescriptor.<com.circleup.events.rpc.EventApi.EventRef, com.circleup.events.rpc.EventApi.Schedule>newBuilder()
              .setType(io.grpc.MethodDescriptor.MethodType.UNARY)
              .setFullMethodName(generateFullMethodName(SERVICE_NAME, "GetReminders"))
              .setSampledToLocalTracing(true)
              .setRequestMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.EventRef.getDefaultInstance()))
              .setResponseMarshaller(io.grpc.protobuf.ProtoUtils.marshaller(
                  com.circleup.events.rpc.EventApi.Schedule.getDefaultInstance()))
              .setSchemaDescriptor(new EventsMethodDescriptorSupplier("GetReminders"))
              .build();
        }
      }
    }
    return getGetRemindersMethod;
  }

  /**
   * Creates a new async stub that supports all call types for the service
   */
  public static EventsStub newStub(io.grpc.Channel channel) {
    io.grpc.stub.AbstractStub.StubFactory<EventsStub> factory =
      new io.grpc.stub.AbstractStub.StubFactory<EventsStub>() {
        @java.lang.Override
        public EventsStub newStub(io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
          return new EventsStub(channel, callOptions);
        }
      };
    return EventsStub.newStub(factory, channel);
  }

  /**
   * Creates a new blocking-style stub that supports all types of calls on the service
   */
  public static EventsBlockingV2Stub newBlockingV2Stub(
      io.grpc.Channel channel) {
    io.grpc.stub.AbstractStub.StubFactory<EventsBlockingV2Stub> factory =
      new io.grpc.stub.AbstractStub.StubFactory<EventsBlockingV2Stub>() {
        @java.lang.Override
        public EventsBlockingV2Stub newStub(io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
          return new EventsBlockingV2Stub(channel, callOptions);
        }
      };
    return EventsBlockingV2Stub.newStub(factory, channel);
  }

  /**
   * Creates a new blocking-style stub that supports unary and streaming output calls on the service
   */
  public static EventsBlockingStub newBlockingStub(
      io.grpc.Channel channel) {
    io.grpc.stub.AbstractStub.StubFactory<EventsBlockingStub> factory =
      new io.grpc.stub.AbstractStub.StubFactory<EventsBlockingStub>() {
        @java.lang.Override
        public EventsBlockingStub newStub(io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
          return new EventsBlockingStub(channel, callOptions);
        }
      };
    return EventsBlockingStub.newStub(factory, channel);
  }

  /**
   * Creates a new ListenableFuture-style stub that supports unary calls on the service
   */
  public static EventsFutureStub newFutureStub(
      io.grpc.Channel channel) {
    io.grpc.stub.AbstractStub.StubFactory<EventsFutureStub> factory =
      new io.grpc.stub.AbstractStub.StubFactory<EventsFutureStub>() {
        @java.lang.Override
        public EventsFutureStub newStub(io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
          return new EventsFutureStub(channel, callOptions);
        }
      };
    return EventsFutureStub.newStub(factory, channel);
  }

  /**
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public interface AsyncService {

    /**
     */
    default void createEvent(com.circleup.events.rpc.EventApi.CreateRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getCreateEventMethod(), responseObserver);
    }

    /**
     */
    default void getEvent(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getGetEventMethod(), responseObserver);
    }

    /**
     */
    default void listEvents(com.circleup.events.rpc.EventApi.ListRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventPage> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getListEventsMethod(), responseObserver);
    }

    /**
     */
    default void updateEvent(com.circleup.events.rpc.EventApi.UpdateRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getUpdateEventMethod(), responseObserver);
    }

    /**
     */
    default void cancelEvent(com.circleup.events.rpc.EventApi.CancelRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getCancelEventMethod(), responseObserver);
    }

    /**
     */
    default void respond(com.circleup.events.rpc.EventApi.RsvpRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getRespondMethod(), responseObserver);
    }

    /**
     */
    default void listParticipants(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Roster> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getListParticipantsMethod(), responseObserver);
    }

    /**
     */
    default void getHistory(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.History> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getGetHistoryMethod(), responseObserver);
    }

    /**
     */
    default void getReminders(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Schedule> responseObserver) {
      io.grpc.stub.ServerCalls.asyncUnimplementedUnaryCall(getGetRemindersMethod(), responseObserver);
    }
  }

  /**
   * Base class for the server implementation of the service Events.
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public static abstract class EventsImplBase
      implements io.grpc.BindableService, AsyncService {

    @java.lang.Override public final io.grpc.ServerServiceDefinition bindService() {
      return EventsGrpc.bindService(this);
    }
  }

  /**
   * A stub to allow clients to do asynchronous rpc calls to service Events.
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public static final class EventsStub
      extends io.grpc.stub.AbstractAsyncStub<EventsStub> {
    private EventsStub(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      super(channel, callOptions);
    }

    @java.lang.Override
    protected EventsStub build(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      return new EventsStub(channel, callOptions);
    }

    /**
     */
    public void createEvent(com.circleup.events.rpc.EventApi.CreateRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getCreateEventMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void getEvent(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getGetEventMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void listEvents(com.circleup.events.rpc.EventApi.ListRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventPage> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getListEventsMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void updateEvent(com.circleup.events.rpc.EventApi.UpdateRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getUpdateEventMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void cancelEvent(com.circleup.events.rpc.EventApi.CancelRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getCancelEventMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void respond(com.circleup.events.rpc.EventApi.RsvpRequest request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getRespondMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void listParticipants(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Roster> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getListParticipantsMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void getHistory(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.History> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getGetHistoryMethod(), getCallOptions()), request, responseObserver);
    }

    /**
     */
    public void getReminders(com.circleup.events.rpc.EventApi.EventRef request,
        io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Schedule> responseObserver) {
      io.grpc.stub.ClientCalls.asyncUnaryCall(
          getChannel().newCall(getGetRemindersMethod(), getCallOptions()), request, responseObserver);
    }
  }

  /**
   * A stub to allow clients to do synchronous rpc calls to service Events.
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public static final class EventsBlockingV2Stub
      extends io.grpc.stub.AbstractBlockingStub<EventsBlockingV2Stub> {
    private EventsBlockingV2Stub(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      super(channel, callOptions);
    }

    @java.lang.Override
    protected EventsBlockingV2Stub build(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      return new EventsBlockingV2Stub(channel, callOptions);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView createEvent(com.circleup.events.rpc.EventApi.CreateRequest request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getCreateEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView getEvent(com.circleup.events.rpc.EventApi.EventRef request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getGetEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventPage listEvents(com.circleup.events.rpc.EventApi.ListRequest request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getListEventsMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView updateEvent(com.circleup.events.rpc.EventApi.UpdateRequest request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getUpdateEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView cancelEvent(com.circleup.events.rpc.EventApi.CancelRequest request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getCancelEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView respond(com.circleup.events.rpc.EventApi.RsvpRequest request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getRespondMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.Roster listParticipants(com.circleup.events.rpc.EventApi.EventRef request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getListParticipantsMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.History getHistory(com.circleup.events.rpc.EventApi.EventRef request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getGetHistoryMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.Schedule getReminders(com.circleup.events.rpc.EventApi.EventRef request) throws io.grpc.StatusException {
      return io.grpc.stub.ClientCalls.blockingV2UnaryCall(
          getChannel(), getGetRemindersMethod(), getCallOptions(), request);
    }
  }

  /**
   * A stub to allow clients to do limited synchronous rpc calls to service Events.
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public static final class EventsBlockingStub
      extends io.grpc.stub.AbstractBlockingStub<EventsBlockingStub> {
    private EventsBlockingStub(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      super(channel, callOptions);
    }

    @java.lang.Override
    protected EventsBlockingStub build(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      return new EventsBlockingStub(channel, callOptions);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView createEvent(com.circleup.events.rpc.EventApi.CreateRequest request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getCreateEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView getEvent(com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getGetEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventPage listEvents(com.circleup.events.rpc.EventApi.ListRequest request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getListEventsMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView updateEvent(com.circleup.events.rpc.EventApi.UpdateRequest request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getUpdateEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView cancelEvent(com.circleup.events.rpc.EventApi.CancelRequest request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getCancelEventMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.EventView respond(com.circleup.events.rpc.EventApi.RsvpRequest request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getRespondMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.Roster listParticipants(com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getListParticipantsMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.History getHistory(com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getGetHistoryMethod(), getCallOptions(), request);
    }

    /**
     */
    public com.circleup.events.rpc.EventApi.Schedule getReminders(com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.blockingUnaryCall(
          getChannel(), getGetRemindersMethod(), getCallOptions(), request);
    }
  }

  /**
   * A stub to allow clients to do ListenableFuture-style rpc calls to service Events.
   * <pre>
   * All calls require x-user-id metadata in the local demo.
   * Dates use RFC 3339 with offsets. Responses are normalized to UTC.
   * </pre>
   */
  public static final class EventsFutureStub
      extends io.grpc.stub.AbstractFutureStub<EventsFutureStub> {
    private EventsFutureStub(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      super(channel, callOptions);
    }

    @java.lang.Override
    protected EventsFutureStub build(
        io.grpc.Channel channel, io.grpc.CallOptions callOptions) {
      return new EventsFutureStub(channel, callOptions);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventView> createEvent(
        com.circleup.events.rpc.EventApi.CreateRequest request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getCreateEventMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventView> getEvent(
        com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getGetEventMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventPage> listEvents(
        com.circleup.events.rpc.EventApi.ListRequest request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getListEventsMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventView> updateEvent(
        com.circleup.events.rpc.EventApi.UpdateRequest request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getUpdateEventMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventView> cancelEvent(
        com.circleup.events.rpc.EventApi.CancelRequest request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getCancelEventMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.EventView> respond(
        com.circleup.events.rpc.EventApi.RsvpRequest request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getRespondMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.Roster> listParticipants(
        com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getListParticipantsMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.History> getHistory(
        com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getGetHistoryMethod(), getCallOptions()), request);
    }

    /**
     */
    public com.google.common.util.concurrent.ListenableFuture<com.circleup.events.rpc.EventApi.Schedule> getReminders(
        com.circleup.events.rpc.EventApi.EventRef request) {
      return io.grpc.stub.ClientCalls.futureUnaryCall(
          getChannel().newCall(getGetRemindersMethod(), getCallOptions()), request);
    }
  }

  private static final int METHODID_CREATE_EVENT = 0;
  private static final int METHODID_GET_EVENT = 1;
  private static final int METHODID_LIST_EVENTS = 2;
  private static final int METHODID_UPDATE_EVENT = 3;
  private static final int METHODID_CANCEL_EVENT = 4;
  private static final int METHODID_RESPOND = 5;
  private static final int METHODID_LIST_PARTICIPANTS = 6;
  private static final int METHODID_GET_HISTORY = 7;
  private static final int METHODID_GET_REMINDERS = 8;

  private static final class MethodHandlers<Req, Resp> implements
      io.grpc.stub.ServerCalls.UnaryMethod<Req, Resp>,
      io.grpc.stub.ServerCalls.ServerStreamingMethod<Req, Resp>,
      io.grpc.stub.ServerCalls.ClientStreamingMethod<Req, Resp>,
      io.grpc.stub.ServerCalls.BidiStreamingMethod<Req, Resp> {
    private final AsyncService serviceImpl;
    private final int methodId;

    MethodHandlers(AsyncService serviceImpl, int methodId) {
      this.serviceImpl = serviceImpl;
      this.methodId = methodId;
    }

    @java.lang.Override
    @java.lang.SuppressWarnings("unchecked")
    public void invoke(Req request, io.grpc.stub.StreamObserver<Resp> responseObserver) {
      switch (methodId) {
        case METHODID_CREATE_EVENT:
          serviceImpl.createEvent((com.circleup.events.rpc.EventApi.CreateRequest) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView>) responseObserver);
          break;
        case METHODID_GET_EVENT:
          serviceImpl.getEvent((com.circleup.events.rpc.EventApi.EventRef) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView>) responseObserver);
          break;
        case METHODID_LIST_EVENTS:
          serviceImpl.listEvents((com.circleup.events.rpc.EventApi.ListRequest) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventPage>) responseObserver);
          break;
        case METHODID_UPDATE_EVENT:
          serviceImpl.updateEvent((com.circleup.events.rpc.EventApi.UpdateRequest) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView>) responseObserver);
          break;
        case METHODID_CANCEL_EVENT:
          serviceImpl.cancelEvent((com.circleup.events.rpc.EventApi.CancelRequest) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView>) responseObserver);
          break;
        case METHODID_RESPOND:
          serviceImpl.respond((com.circleup.events.rpc.EventApi.RsvpRequest) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.EventView>) responseObserver);
          break;
        case METHODID_LIST_PARTICIPANTS:
          serviceImpl.listParticipants((com.circleup.events.rpc.EventApi.EventRef) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Roster>) responseObserver);
          break;
        case METHODID_GET_HISTORY:
          serviceImpl.getHistory((com.circleup.events.rpc.EventApi.EventRef) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.History>) responseObserver);
          break;
        case METHODID_GET_REMINDERS:
          serviceImpl.getReminders((com.circleup.events.rpc.EventApi.EventRef) request,
              (io.grpc.stub.StreamObserver<com.circleup.events.rpc.EventApi.Schedule>) responseObserver);
          break;
        default:
          throw new AssertionError();
      }
    }

    @java.lang.Override
    @java.lang.SuppressWarnings("unchecked")
    public io.grpc.stub.StreamObserver<Req> invoke(
        io.grpc.stub.StreamObserver<Resp> responseObserver) {
      switch (methodId) {
        default:
          throw new AssertionError();
      }
    }
  }

  public static final io.grpc.ServerServiceDefinition bindService(AsyncService service) {
    return io.grpc.ServerServiceDefinition.builder(getServiceDescriptor())
        .addMethod(
          getCreateEventMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.CreateRequest,
              com.circleup.events.rpc.EventApi.EventView>(
                service, METHODID_CREATE_EVENT)))
        .addMethod(
          getGetEventMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.EventRef,
              com.circleup.events.rpc.EventApi.EventView>(
                service, METHODID_GET_EVENT)))
        .addMethod(
          getListEventsMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.ListRequest,
              com.circleup.events.rpc.EventApi.EventPage>(
                service, METHODID_LIST_EVENTS)))
        .addMethod(
          getUpdateEventMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.UpdateRequest,
              com.circleup.events.rpc.EventApi.EventView>(
                service, METHODID_UPDATE_EVENT)))
        .addMethod(
          getCancelEventMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.CancelRequest,
              com.circleup.events.rpc.EventApi.EventView>(
                service, METHODID_CANCEL_EVENT)))
        .addMethod(
          getRespondMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.RsvpRequest,
              com.circleup.events.rpc.EventApi.EventView>(
                service, METHODID_RESPOND)))
        .addMethod(
          getListParticipantsMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.EventRef,
              com.circleup.events.rpc.EventApi.Roster>(
                service, METHODID_LIST_PARTICIPANTS)))
        .addMethod(
          getGetHistoryMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.EventRef,
              com.circleup.events.rpc.EventApi.History>(
                service, METHODID_GET_HISTORY)))
        .addMethod(
          getGetRemindersMethod(),
          io.grpc.stub.ServerCalls.asyncUnaryCall(
            new MethodHandlers<
              com.circleup.events.rpc.EventApi.EventRef,
              com.circleup.events.rpc.EventApi.Schedule>(
                service, METHODID_GET_REMINDERS)))
        .build();
  }

  private static abstract class EventsBaseDescriptorSupplier
      implements io.grpc.protobuf.ProtoFileDescriptorSupplier, io.grpc.protobuf.ProtoServiceDescriptorSupplier {
    EventsBaseDescriptorSupplier() {}

    @java.lang.Override
    public com.google.protobuf.Descriptors.FileDescriptor getFileDescriptor() {
      return com.circleup.events.rpc.EventApi.getDescriptor();
    }

    @java.lang.Override
    public com.google.protobuf.Descriptors.ServiceDescriptor getServiceDescriptor() {
      return getFileDescriptor().findServiceByName("Events");
    }
  }

  private static final class EventsFileDescriptorSupplier
      extends EventsBaseDescriptorSupplier {
    EventsFileDescriptorSupplier() {}
  }

  private static final class EventsMethodDescriptorSupplier
      extends EventsBaseDescriptorSupplier
      implements io.grpc.protobuf.ProtoMethodDescriptorSupplier {
    private final java.lang.String methodName;

    EventsMethodDescriptorSupplier(java.lang.String methodName) {
      this.methodName = methodName;
    }

    @java.lang.Override
    public com.google.protobuf.Descriptors.MethodDescriptor getMethodDescriptor() {
      return getServiceDescriptor().findMethodByName(methodName);
    }
  }

  private static volatile io.grpc.ServiceDescriptor serviceDescriptor;

  public static io.grpc.ServiceDescriptor getServiceDescriptor() {
    io.grpc.ServiceDescriptor result = serviceDescriptor;
    if (result == null) {
      synchronized (EventsGrpc.class) {
        result = serviceDescriptor;
        if (result == null) {
          serviceDescriptor = result = io.grpc.ServiceDescriptor.newBuilder(SERVICE_NAME)
              .setSchemaDescriptor(new EventsFileDescriptorSupplier())
              .addMethod(getCreateEventMethod())
              .addMethod(getGetEventMethod())
              .addMethod(getListEventsMethod())
              .addMethod(getUpdateEventMethod())
              .addMethod(getCancelEventMethod())
              .addMethod(getRespondMethod())
              .addMethod(getListParticipantsMethod())
              .addMethod(getGetHistoryMethod())
              .addMethod(getGetRemindersMethod())
              .build();
        }
      }
    }
    return result;
  }
}
